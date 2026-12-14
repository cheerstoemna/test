"""Train the fire photo CNN from a folder of labelled images, on the CPU.

Dataset layout (one folder per class; the folder names become the labels):

    dataset/
        fire/       *.jpg | *.jpeg | *.png | *.webp | *.bmp
        no_fire/    ...
        smoke/      ... (optional third class)

Run from the analytics-service folder:

    .venv\\Scripts\\python.exe -m training.train --data dataset --epochs 25

It writes models/fire_cnn.pt (the model the API loads) and models/fire_cnn_report.json
(dataset counts, settings and the test results to quote in the report).
"""
from __future__ import annotations

import argparse
import copy
import hashlib
import json
import random
import sys
import time
from collections import Counter
from datetime import datetime, timezone
from pathlib import Path

import torch
from PIL import Image
from torch import nn
from torch.utils.data import DataLoader, Dataset

sys.path.insert(0, str(Path(__file__).resolve().parent.parent))
from fire_model import ARCHITECTURES, build_model, eval_transform, label_for, load_image, save_checkpoint, train_transform  # noqa: E402

IMAGE_EXTENSIONS = {".jpg", ".jpeg", ".png", ".webp", ".bmp"}


def parse_args(argv: list[str] | None) -> argparse.Namespace:
    parser = argparse.ArgumentParser(description="Train the ReVerde fire photo CNN.")
    parser.add_argument("--data", default="dataset", help="folder with one sub-folder per class")
    parser.add_argument("--out", default="models/fire_cnn.pt", help="where to save the trained model")
    parser.add_argument("--epochs", type=int, default=25)
    parser.add_argument("--batch-size", type=int, default=32)
    parser.add_argument("--lr", type=float, default=1e-3, help="learning rate")
    parser.add_argument("--patience", type=int, default=6, help="stop after this many epochs without improvement")
    parser.add_argument("--seed", type=int, default=42, help="fixes the split and training for repeatable results")
    parser.add_argument("--version", default="fire-cnn-v1", help="model version returned by the API")
    parser.add_argument("--limit-per-class", type=int, default=0, help="use at most N images per class (0 = all)")
    parser.add_argument("--threads", type=int, default=0, help="CPU threads for PyTorch (0 = default)")
    parser.add_argument("--architecture", choices=ARCHITECTURES, default="fire-cnn",
                        help="fire-cnn: our CNN from scratch; resnet18: ImageNet-pretrained ResNet-18, fine-tuned")
    parser.add_argument("--pretrained", default="models/pretrained/resnet18-imagenet1k-v1.pth",
                        help="ImageNet weights for --architecture resnet18")
    return parser.parse_args(argv)


def scan_dataset(root: Path, limit: int, seed: int):
    """List usable images per class. Unreadable files and exact duplicates are skipped and counted."""
    if not root.is_dir():
        raise SystemExit(f"Dataset folder not found: {root.resolve()}")
    classes = sorted(p.name for p in root.iterdir() if p.is_dir() and not p.name.startswith("."))
    if len(classes) < 2:
        raise SystemExit(f"Need at least two class folders (for example fire and no_fire) in {root.resolve()}")
    samples, skipped, seen = [], Counter(), set()
    rng = random.Random(seed)
    for index, name in enumerate(classes):
        files = sorted(p for p in (root / name).rglob("*") if p.suffix.lower() in IMAGE_EXTENSIONS)
        rng.shuffle(files)
        kept = 0
        for path in files:
            if limit and kept >= limit:
                break
            digest = hashlib.md5(path.read_bytes()).hexdigest()
            if digest in seen:
                skipped["duplicate"] += 1
                continue
            try:
                with Image.open(path) as image:
                    image.verify()
            except Exception:  # corrupt or not really an image
                skipped["unreadable"] += 1
                continue
            seen.add(digest)
            samples.append((path, index))
            kept += 1
        if kept == 0:
            raise SystemExit(f"Class folder '{name}' has no readable images.")
    return classes, samples, skipped


def stratified_split(samples, seed: int, train=0.70, validation=0.15):
    """Split every class 70/15/15 so each part keeps the same fire/no-fire balance."""
    rng = random.Random(seed)
    by_class: dict[int, list] = {}
    for sample in samples:
        by_class.setdefault(sample[1], []).append(sample)
    parts = ([], [], [])
    for items in by_class.values():
        rng.shuffle(items)
        n_train = max(1, round(len(items) * train))
        n_val = max(1, round(len(items) * validation))
        parts[0].extend(items[:n_train])
        parts[1].extend(items[n_train:n_train + n_val])
        parts[2].extend(items[n_train + n_val:])
    for part in parts:
        rng.shuffle(part)
    return parts


class ImageList(Dataset):
    def __init__(self, samples, transform):
        self.samples, self.transform = samples, transform

    def __len__(self):
        return len(self.samples)

    def __getitem__(self, index):
        path, target = self.samples[index]
        return self.transform(load_image(path)), target


def run_epoch(model, loader, loss_fn, optimizer=None):
    training = optimizer is not None
    model.train(training)
    total_loss, correct, count = 0.0, 0, 0
    with torch.set_grad_enabled(training):
        for images, targets in loader:
            outputs = model(images)
            loss = loss_fn(outputs, targets)
            if training:
                optimizer.zero_grad()
                loss.backward()
                optimizer.step()
            total_loss += loss.item() * len(targets)
            correct += (outputs.argmax(1) == targets).sum().item()
            count += len(targets)
    return total_loss / max(count, 1), correct / max(count, 1)


@torch.inference_mode()
def evaluate(model, loader, classes):
    """Accuracy, per-class precision/recall/F1 and the confusion matrix (rows = truth, columns = prediction)."""
    model.eval()
    size = len(classes)
    matrix = [[0] * size for _ in range(size)]
    for images, targets in loader:
        for truth, guess in zip(targets.tolist(), model(images).argmax(1).tolist()):
            matrix[truth][guess] += 1
    total = sum(map(sum, matrix))
    per_class = {}
    for i, name in enumerate(classes):
        tp = matrix[i][i]
        predicted = sum(matrix[r][i] for r in range(size))
        actual = sum(matrix[i])
        precision = tp / predicted if predicted else 0.0
        recall = tp / actual if actual else 0.0
        f1 = 2 * precision * recall / (precision + recall) if precision + recall else 0.0
        per_class[label_for(name)] = {"precision": round(precision, 4), "recall": round(recall, 4),
                                      "f1": round(f1, 4), "support": actual}
    accuracy = sum(matrix[i][i] for i in range(size)) / total if total else 0.0
    return {"accuracy": round(accuracy, 4), "perClass": per_class,
            "confusionMatrix": {"labels": [label_for(c) for c in classes], "rowsAreTruth": matrix}}


def main(argv: list[str] | None = None) -> dict:
    args = parse_args(argv)
    random.seed(args.seed)
    torch.manual_seed(args.seed)
    if args.threads:
        torch.set_num_threads(args.threads)

    classes, samples, skipped = scan_dataset(Path(args.data), args.limit_per_class, args.seed)
    train_set, val_set, test_set = stratified_split(samples, args.seed)
    counts = Counter(classes[t] for _, t in samples)
    print(f"Classes: {classes} | images: {dict(counts)} | skipped: {dict(skipped)}")
    print(f"Split: train {len(train_set)}, validation {len(val_set)}, test {len(test_set)}")

    loaders = {
        "train": DataLoader(ImageList(train_set, train_transform(args.architecture)), batch_size=args.batch_size, shuffle=True),
        "val": DataLoader(ImageList(val_set, eval_transform(args.architecture)), batch_size=args.batch_size),
        "test": DataLoader(ImageList(test_set, eval_transform(args.architecture)), batch_size=args.batch_size),
    }

    # Weight rare classes more, so an unbalanced dataset does not teach "always answer the big class".
    train_counts = Counter(t for _, t in train_set)
    weights = torch.tensor([len(train_set) / (len(classes) * train_counts[i]) for i in range(len(classes))])
    loss_fn = nn.CrossEntropyLoss(weight=weights)
    if args.architecture == "resnet18" and not Path(args.pretrained).is_file():
        raise SystemExit(f"Pretrained weights not found: {args.pretrained}")
    model = build_model(args.architecture, len(classes), args.pretrained if args.architecture == "resnet18" else None)
    trainable = [p for p in model.parameters() if p.requires_grad]  # ResNet-18: only layer4 and the new layer
    optimizer = torch.optim.AdamW(trainable, lr=args.lr, weight_decay=1e-4)
    scheduler = torch.optim.lr_scheduler.ReduceLROnPlateau(optimizer, factor=0.5, patience=2)

    best_loss, best_state, best_epoch, waited, history = float("inf"), None, 0, 0, []
    for epoch in range(1, args.epochs + 1):
        started = time.time()
        train_loss, train_acc = run_epoch(model, loaders["train"], loss_fn, optimizer)
        val_loss, val_acc = run_epoch(model, loaders["val"], loss_fn)
        scheduler.step(val_loss)
        history.append({"epoch": epoch, "trainLoss": round(train_loss, 4), "trainAccuracy": round(train_acc, 4),
                        "validationLoss": round(val_loss, 4), "validationAccuracy": round(val_acc, 4)})
        print(f"Epoch {epoch:2d}/{args.epochs} | train loss {train_loss:.3f} acc {train_acc:.3f} | "
              f"val loss {val_loss:.3f} acc {val_acc:.3f} | {time.time() - started:.0f}s")
        if val_loss < best_loss:
            best_loss, best_state, best_epoch, waited = val_loss, copy.deepcopy(model.state_dict()), epoch, 0
        else:
            waited += 1
            if waited >= args.patience:
                print(f"No improvement for {args.patience} epochs: stopping early.")
                break

    # Keep the epoch that did best on validation, then measure it once on the untouched test images.
    model.load_state_dict(best_state)
    test = evaluate(model, loaders["test"], classes)
    trained_at = datetime.now(timezone.utc).isoformat(timespec="seconds")
    report = {
        "modelVersion": args.version, "trainedAt": trained_at, "classes": [label_for(c) for c in classes],
        "dataset": {"folder": str(Path(args.data)), "imagesPerClass": dict(counts), "skipped": dict(skipped),
                    "split": {"train": len(train_set), "validation": len(val_set), "test": len(test_set)}},
        "settings": {"architecture": args.architecture, "epochs": args.epochs, "batchSize": args.batch_size, "learningRate": args.lr,
                     "seed": args.seed, "bestEpoch": best_epoch},
        "test": test, "history": history,
    }
    save_checkpoint(args.out, model, classes, args.version, trained_at,
                    {"testAccuracy": test["accuracy"], "perClass": test["perClass"]}, args.architecture)
    report_path = Path(args.out).with_name(Path(args.out).stem + "_report.json")
    report_path.write_text(json.dumps(report, indent=2), encoding="utf-8")

    print(f"\nTest accuracy: {test['accuracy']:.3f}")
    for name, values in test["perClass"].items():
        print(f"  {name:8s} precision {values['precision']:.3f}  recall {values['recall']:.3f}  "
              f"(n={values['support']})")
    print(f"Confusion matrix (rows = truth, columns = prediction, order {test['confusionMatrix']['labels']}):")
    for row in test["confusionMatrix"]["rowsAreTruth"]:
        print("  ", row)
    print(f"Saved model to {args.out} and report to {report_path}")
    return report


if __name__ == "__main__":
    main()

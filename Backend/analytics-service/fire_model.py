"""Fire photo classifier: the networks, their image preparation, and loading a trained model file.

Two architectures:
- "fire-cnn": FireCNN, our own small CNN trained from scratch (fire-cnn-v1/v2/v3).
- "resnet18": ResNet-18 pretrained on ImageNet (He et al., 2016; weights from torchvision), fine-tuned on our
  fire / no-fire photos (transfer learning). It already knows people, clothes, screens and trees, so it relies
  less on "orange = fire" than a network trained from scratch on a few thousand photos.

The model file records its architecture, so the API loads either. Training (training/train.py) and the API
(main.py) share this module, so a photo is prepared exactly the same way when the model learns and when it answers.
"""
from __future__ import annotations

from dataclasses import dataclass, field
from pathlib import Path
from typing import BinaryIO

import torch
from PIL import Image, ImageOps
from torch import nn
from torchvision import models, transforms

IMAGE_SIZE = 128
# Normalisation used for every image, in training and in prediction.
MEAN = (0.5, 0.5, 0.5)
STD = (0.5, 0.5, 0.5)
# Input size and normalisation per architecture. ResNet-18 must see images the way it saw ImageNet.
SPECS = {
    "fire-cnn": {"size": IMAGE_SIZE, "mean": MEAN, "std": STD},
    "resnet18": {"size": 224, "mean": (0.485, 0.456, 0.406), "std": (0.229, 0.224, 0.225)},
}
ARCHITECTURES = tuple(SPECS)
# Refuse absurdly large images before decoding them (decompression-bomb protection).
Image.MAX_IMAGE_PIXELS = 50_000_000


class FireCNN(nn.Module):
    """Small convolutional network, trained from scratch (no pretrained weights).

    Four blocks of convolution -> batch norm -> ReLU -> max pooling learn colour, texture and shape
    patterns (flames, smoke, glow). Global average pooling then a linear layer give one score per class.
    About 0.46 million parameters, so it trains on a laptop CPU.
    """

    def __init__(self, num_classes: int):
        super().__init__()

        def block(inputs: int, outputs: int) -> nn.Sequential:
            return nn.Sequential(
                nn.Conv2d(inputs, outputs, kernel_size=3, padding=1, bias=False),
                nn.BatchNorm2d(outputs),
                nn.ReLU(inplace=True),
                nn.Conv2d(outputs, outputs, kernel_size=3, padding=1, bias=False),
                nn.BatchNorm2d(outputs),
                nn.ReLU(inplace=True),
                nn.MaxPool2d(2),
            )

        self.features = nn.Sequential(block(3, 32), block(32, 64), block(64, 96), block(96, 128))
        self.classifier = nn.Sequential(
            nn.AdaptiveAvgPool2d(1),
            nn.Flatten(),
            nn.Dropout(0.3),
            nn.Linear(128, num_classes),
        )

    def forward(self, images: torch.Tensor) -> torch.Tensor:
        return self.classifier(self.features(images))


class FireResNet(nn.Module):
    """ResNet-18 with a new last layer (fire / no fire). Transfer learning.

    The early layers (edges, textures, shapes learnt on ImageNet) stay frozen; only the last block (layer4)
    and the new classifier learn from our photos. That needs few photos and little CPU time.
    """

    def __init__(self, num_classes: int, pretrained: str | Path | None = None):
        super().__init__()
        self.net = models.resnet18(weights=None)
        if pretrained is not None:  # training only; a saved fire model already contains every weight
            self.net.load_state_dict(torch.load(pretrained, map_location="cpu", weights_only=True))
        self.net.fc = nn.Sequential(nn.Dropout(0.3), nn.Linear(self.net.fc.in_features, num_classes))
        self.frozen = nn.ModuleList([self.net.conv1, self.net.bn1, self.net.layer1, self.net.layer2, self.net.layer3])
        for part in self.frozen:
            for parameter in part.parameters():
                parameter.requires_grad = False

    def train(self, mode: bool = True) -> "FireResNet":
        super().train(mode)
        self.frozen.eval()  # keep the ImageNet batch-norm statistics of the frozen layers
        return self

    def forward(self, images: torch.Tensor) -> torch.Tensor:
        return self.net(images)


def build_model(architecture: str, num_classes: int, pretrained: str | Path | None = None) -> nn.Module:
    if architecture == "fire-cnn":
        return FireCNN(num_classes)
    if architecture == "resnet18":
        return FireResNet(num_classes, pretrained)
    raise ValueError(f"Unknown architecture {architecture!r}; use one of {ARCHITECTURES}")


def load_image(source: str | Path | BinaryIO) -> Image.Image:
    """Open an image as RGB, applying the phone's EXIF rotation so photos are upright."""
    with Image.open(source) as image:
        image.load()
        return ImageOps.exif_transpose(image).convert("RGB")


def eval_transform(architecture: str = "fire-cnn") -> transforms.Compose:
    """Preparation for prediction, validation and test: resize, centre-crop, normalise."""
    spec = SPECS[architecture]
    return transforms.Compose([
        transforms.Resize(int(spec["size"] * 1.1)),
        transforms.CenterCrop(spec["size"]),
        transforms.ToTensor(),
        transforms.Normalize(spec["mean"], spec["std"]),
    ])


def train_transform(architecture: str = "fire-cnn") -> transforms.Compose:
    """Preparation for training, with random changes so the model generalises instead of memorising.

    Hue is left untouched on purpose: colour is a key fire signal, and shifting it could turn
    flames green or blue.
    """
    spec = SPECS[architecture]
    return transforms.Compose([
        transforms.RandomResizedCrop(spec["size"], scale=(0.6, 1.0)),
        transforms.RandomHorizontalFlip(),
        transforms.RandomRotation(10),
        transforms.ColorJitter(brightness=0.25, contrast=0.25, saturation=0.2),
        transforms.ToTensor(),
        transforms.Normalize(spec["mean"], spec["std"]),
    ])


def label_for(class_name: str) -> str:
    """Folder name -> API label: fire -> FIRE, no_fire -> NO_FIRE, smoke -> SMOKE."""
    return class_name.strip().upper().replace("-", "_").replace(" ", "_")


@dataclass
class Prediction:
    label: str
    confidence: float
    probabilities: dict[str, float]


@dataclass
class FireClassifier:
    """A trained model loaded from disk, ready to classify photos."""

    model: nn.Module
    classes: list[str]
    model_version: str
    trained_at: str | None = None
    metrics: dict = field(default_factory=dict)
    architecture: str = "fire-cnn"

    @classmethod
    def load(cls, path: str | Path) -> "FireClassifier":
        checkpoint = torch.load(path, map_location="cpu", weights_only=True)
        classes = list(checkpoint["classes"])
        architecture = checkpoint.get("architecture", "fire-cnn")  # files from before ResNet support
        model = build_model(architecture, len(classes))
        model.load_state_dict(checkpoint["state_dict"])
        model.eval()
        return cls(model=model, classes=classes, model_version=checkpoint["model_version"],
                   trained_at=checkpoint.get("trained_at"), metrics=checkpoint.get("metrics", {}),
                   architecture=architecture)

    @torch.inference_mode()
    def predict(self, image: Image.Image) -> Prediction:
        batch = eval_transform(self.architecture)(image).unsqueeze(0)
        probabilities = torch.softmax(self.model(batch), dim=1)[0]
        best = int(torch.argmax(probabilities))
        return Prediction(
            label=label_for(self.classes[best]),
            confidence=round(float(probabilities[best]), 4),
            probabilities={label_for(name): round(float(p), 4) for name, p in zip(self.classes, probabilities)},
        )


def save_checkpoint(path: str | Path, model: nn.Module, classes: list[str], model_version: str,
                    trained_at: str, metrics: dict, architecture: str = "fire-cnn") -> None:
    Path(path).parent.mkdir(parents=True, exist_ok=True)
    torch.save({
        "state_dict": model.state_dict(),
        "classes": classes,
        "model_version": model_version,
        "trained_at": trained_at,
        "metrics": metrics,
        "image_size": SPECS[architecture]["size"],
        "architecture": architecture,
    }, path)

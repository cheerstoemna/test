"""Fire photo classifier: the CNN, its image preparation, and loading a trained model file.

Training (training/train.py) and the API (main.py) share this module, so a photo is prepared
exactly the same way when the model learns and when it answers.
"""
from __future__ import annotations

from dataclasses import dataclass, field
from pathlib import Path
from typing import BinaryIO

import torch
from PIL import Image, ImageOps
from torch import nn
from torchvision import transforms

IMAGE_SIZE = 128
# Normalisation used for every image, in training and in prediction.
MEAN = (0.5, 0.5, 0.5)
STD = (0.5, 0.5, 0.5)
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


def load_image(source: str | Path | BinaryIO) -> Image.Image:
    """Open an image as RGB, applying the phone's EXIF rotation so photos are upright."""
    with Image.open(source) as image:
        image.load()
        return ImageOps.exif_transpose(image).convert("RGB")


def eval_transform() -> transforms.Compose:
    """Preparation for prediction, validation and test: resize, centre-crop, normalise."""
    return transforms.Compose([
        transforms.Resize(int(IMAGE_SIZE * 1.1)),
        transforms.CenterCrop(IMAGE_SIZE),
        transforms.ToTensor(),
        transforms.Normalize(MEAN, STD),
    ])


def train_transform() -> transforms.Compose:
    """Preparation for training, with random changes so the model generalises instead of memorising.

    Hue is left untouched on purpose: colour is a key fire signal, and shifting it could turn
    flames green or blue.
    """
    return transforms.Compose([
        transforms.RandomResizedCrop(IMAGE_SIZE, scale=(0.6, 1.0)),
        transforms.RandomHorizontalFlip(),
        transforms.RandomRotation(10),
        transforms.ColorJitter(brightness=0.25, contrast=0.25, saturation=0.2),
        transforms.ToTensor(),
        transforms.Normalize(MEAN, STD),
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

    model: FireCNN
    classes: list[str]
    model_version: str
    trained_at: str | None = None
    metrics: dict = field(default_factory=dict)

    @classmethod
    def load(cls, path: str | Path) -> "FireClassifier":
        checkpoint = torch.load(path, map_location="cpu", weights_only=True)
        classes = list(checkpoint["classes"])
        model = FireCNN(len(classes))
        model.load_state_dict(checkpoint["state_dict"])
        model.eval()
        return cls(model=model, classes=classes, model_version=checkpoint["model_version"],
                   trained_at=checkpoint.get("trained_at"), metrics=checkpoint.get("metrics", {}))

    @torch.inference_mode()
    def predict(self, image: Image.Image) -> Prediction:
        batch = eval_transform()(image).unsqueeze(0)
        probabilities = torch.softmax(self.model(batch), dim=1)[0]
        best = int(torch.argmax(probabilities))
        return Prediction(
            label=label_for(self.classes[best]),
            confidence=round(float(probabilities[best]), 4),
            probabilities={label_for(name): round(float(p), 4) for name, p in zip(self.classes, probabilities)},
        )


def save_checkpoint(path: str | Path, model: FireCNN, classes: list[str], model_version: str,
                    trained_at: str, metrics: dict) -> None:
    Path(path).parent.mkdir(parents=True, exist_ok=True)
    torch.save({
        "state_dict": model.state_dict(),
        "classes": classes,
        "model_version": model_version,
        "trained_at": trained_at,
        "metrics": metrics,
        "image_size": IMAGE_SIZE,
    }, path)

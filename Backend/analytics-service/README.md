# Analytics Service

FastAPI demonstration service for technological diversity.

- Port: 8090
- Run: .venv\\Scripts\\python.exe -m uvicorn main:app --port 8090 --reload
- Swagger UI: http://localhost:8090/docs
- OpenAPI: http://localhost:8090/openapi.json

When starting the Java services in IntelliJ, start this Python service separately.
From the repository root in PowerShell:

```powershell
./Backend/analytics-service/start.ps1
```

Keep that terminal running. The script avoids duplicate instances, advertises its
loopback address to Eureka, and waits for Ctrl+C to stop. Start Eureka first.
The gateway uses discovery, so allow its registry to refresh after startup.
Test through the gateway at http://localhost:18080/analytics/hello or select
Analytics at http://localhost:18080/swagger-ui.html. A 503 means no reachable
Analytics instance has been discovered; running the Angular client alone does
not start the Python backend.

## Fire-risk prediction (contract C17)

`POST /predict/fire-risk` (through the gateway: `/analytics/predict/fire-risk`) returns `riskScore` (0-100), `riskLevel`
(`LOW`, `MODERATE`, `HIGH`, `VERY_HIGH`) and `modelVersion` for one weather observation. The model is the rule-based
`rules-v1` in `risk_model.py`; fire-risk-service keeps an identical fallback (`RuleBasedRiskCalculator`), and both test suites
assert the same parity table. Replace `predict_score()` with a trained model when one exists and change `MODEL_VERSION`.

## Fire photo classifier (CNN with transfer learning, no external API)

`POST /predict/fire-image` classifies an incident photo (multipart field `image`, JPEG/PNG/WEBP, max 10 MB)
and returns `label` (FIRE / NO_FIRE), `confidence`, `probabilities`, `modelVersion` and `analyzedAt`.
Errors: 400 unreadable or unsupported image, 413 too large, 503 model not trained yet.
`GET /model-info` shows the loaded model and its test results. Photos are never stored here.

The shipped model is ResNet-18 pretrained on ImageNet, fine-tuned on our fire / no-fire photos (`fire_model.py`,
architecture `resnet18`). Our own small CNN trained from scratch (`fire-cnn`) is kept as the baseline. The model
file contains every weight, so nothing is downloaded at run time and the service works offline.

### Environment (Python 3.11 or 3.12; PyTorch does not support newer versions yet)

```powershell
py -3.11 -m venv .venv
.venv\Scripts\python.exe -m pip install -r requirements.txt
```

### Train

Put the images in `dataset/` (ignored by Git), one folder per class:

```
dataset/fire/      fire photos
dataset/no_fire/   forests, sunsets, autumn leaves, fog, red lights... (things that look like fire matter most)
```

```powershell
# ResNet-18 (shipped model). Needs the ImageNet weights once, in models/pretrained/ (ignored by Git):
.venv\Scripts\python.exe -c "import torch; from torchvision.models import ResNet18_Weights as W; torch.save(W.IMAGENET1K_V1.get_state_dict(), 'models/pretrained/resnet18-imagenet1k-v1.pth')"
.venv\Scripts\python.exe -m training.train --data dataset --architecture resnet18 --epochs 10 --patience 3 --lr 0.0005 --version fire-resnet18-v1
# Our CNN from scratch (baseline):
.venv\Scripts\python.exe -m training.train --data dataset --epochs 25
```

For ResNet-18 only the last block and the new fire / no-fire layer learn; the earlier layers keep their ImageNet weights.

Training splits each class 70% train / 15% validation / 15% test, skips unreadable files and exact
duplicates, keeps the epoch with the best validation loss, and stops early when it stops improving.
It writes `models/fire_cnn.pt` and `models/fire_cnn_report.json` (accuracy, precision/recall per class,
confusion matrix). On a laptop CPU, expect about 3 minutes per epoch for 2,000 training images.
Restart the service to load a new model. Cite the dataset and its licence in the project report.

The shipped model is `fire-resnet18-v1`: test accuracy 0.994 on 679 test photos (FIRE recall 1.000, NO_FIRE recall
0.991, 4 false alarms of 436). On the same test photos our own CNN scores 0.965 (`fire-cnn-v2`) and 0.975 (`fire-cnn-v3`),
and it was fooled by a red shirt, fingers in front of a webcam, a fire shown on a screen and a plain orange gradient;
ResNet-18 classifies all of these correctly. Older models: `models/fire_cnn_v1.pt`, `fire_cnn_v2.pt`, `fire_cnn_v3.pt`.

History of our own CNN: `fire-cnn-v1`
(`models/fire_cnn_v1.pt`) was trained with forest landscapes only as `no_fire`, learned "warm colours = fire" and
called an indoor webcam selfie fire at 99%. v2 adds hard negatives to `no_fire`:

- Caltech-101 (Fei-Fei, Fergus, Perona, 2004): all `Faces` photos plus 8 random photos from each other category (1,227 images).
- Oxford 102 Flowers (Nilsback, Zisserman, 2008): the 500 photos with the most red/orange/yellow (500 images).

v3 and the ResNet-18 model also use the DeepFire dataset (Khan, Hassan, Shahab et al., 2022, "DeepFire: A Novel
Dataset and Deep Transfer Learning Benchmark for Forest Fire Detection"): 950 forest-fire and 950 forest photos.
99 near-duplicates (perceptual hash) were removed. Final dataset: 1,616 fire and 2,911 no-fire photos.

ResNet-18: He, Zhang, Ren, Sun, "Deep Residual Learning for Image Recognition", CVPR 2016. ImageNet weights from
torchvision (BSD licence; ImageNet is provided for non-commercial research and education).

## Incident photo checks (no model needed)

- `POST /photos/fingerprint` (multipart field `image`) returns a 64-bit perceptual hash (`phash-64`). Re-saved,
  resized or slightly edited copies of a photo get nearly the same fingerprint. `/predict/fire-image` also
  returns `fingerprint`, so Incident gets both from one call. Damage photos without flames can be
  fingerprinted too.
- `POST /photos/compare` `{"first": "...", "second": "..."}` returns the differing bits; 10 or fewer means the
  same photo. Incident can do this itself in Java: `Long.bitCount(Long.parseUnsignedLong(a, 16) ^ Long.parseUnsignedLong(b, 16))`.
- `POST /incidents/group` takes `{"reports": [{"id", "latitude", "longitude", "occurredAt"}], "maxDistanceKm": 2,
  "maxHoursApart": 6}` and returns groups of reports that probably describe the same fire (largest first, with
  centre, spread and first/last seen). Linked reports form one group, so a spreading fire stays together.
  `occurredAt` may be a date-time or a plain date (today's `fireDate`); with dates only, the same or neighbouring
  day matches. It only suggests: the officer decides whether to merge.

### Tests

```powershell
.venv\Scripts\python.exe -m pytest
```

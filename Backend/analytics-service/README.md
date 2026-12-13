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

## Fire photo classifier (own CNN, no external API)

`POST /predict/fire-image` classifies an incident photo (multipart field `image`, JPEG/PNG/WEBP, max 10 MB)
and returns `label` (FIRE / NO_FIRE), `confidence`, `probabilities`, `modelVersion` and `analyzedAt`.
Errors: 400 unreadable or unsupported image, 413 too large, 503 model not trained yet.
`GET /model-info` shows the loaded model and its test results. Photos are never stored here.

The model is a small CNN (`fire_model.py`) trained from scratch on the CPU. Nothing is downloaded at run time.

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
.venv\Scripts\python.exe -m training.train --data dataset --epochs 25
```

Training splits each class 70% train / 15% validation / 15% test, skips unreadable files and exact
duplicates, keeps the epoch with the best validation loss, and stops early when it stops improving.
It writes `models/fire_cnn.pt` and `models/fire_cnn_report.json` (accuracy, precision/recall per class,
confusion matrix). On a laptop CPU, expect about 3 minutes per epoch for 2,000 training images.
Restart the service to load a new model. Cite the dataset and its licence in the project report.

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

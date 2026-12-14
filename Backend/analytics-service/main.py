"""Analytics API: connectivity endpoints and the fire photo classifier used by incident-service."""
from contextlib import asynccontextmanager
from copy import deepcopy
from datetime import datetime, timezone
import io
import logging
import os
from pathlib import Path
from typing import Literal, Optional

from datetime import date

from fastapi import FastAPI, File, HTTPException, Request, UploadFile
from pydantic import BaseModel, Field, field_validator

from incident_tools import Report, camera_metadata, distance_km, fingerprint, fingerprint_distance, group_reports

SAME_PHOTO_MAX_DISTANCE = 10

log = logging.getLogger("analytics")
SERVICE_DIR = Path(__file__).resolve().parent
ACCEPTED_FORMATS = {"JPEG", "PNG", "WEBP"}


def load_classifier():
    """Load the trained CNN once at startup. Without a model file the service still runs; predictions return 503."""
    path = Path(os.getenv("FIRE_MODEL_PATH", SERVICE_DIR / "models" / "fire_cnn.pt"))
    if not path.is_file():
        log.warning("Fire model not found at %s; /predict/fire-image will answer 503 until it is trained.", path)
        return None
    from fire_model import FireClassifier
    classifier = FireClassifier.load(path)
    log.warning("Loaded fire model %s (%s)", classifier.model_version, ", ".join(classifier.classes))
    return classifier

import risk_model


@asynccontextmanager
async def lifespan(app: FastAPI):
    app.state.classifier = load_classifier()
    client = None
    if os.getenv("EUREKA_ENABLED", "true").lower() == "true":
        from py_eureka_client.eureka_client import EurekaClient

        host = os.getenv("SERVICE_HOST", "localhost")
        port = int(os.getenv("SERVER_PORT", "8090"))
        client = EurekaClient(
            eureka_server=os.getenv("EUREKA_URL", "http://localhost:8761/eureka/"),
            app_name="ANALYTICS-SERVICE",
            instance_host=host,
            instance_ip=os.getenv("SERVICE_IP", "127.0.0.1"),
            instance_port=port,
            instance_id=f"{host}:analytics-service:{port}",
            health_check_url=f"http://{host}:{port}/health",
            status_page_url=f"http://{host}:{port}/docs",
        )
        await client.start()
    try:
        yield
    finally:
        if client is not None:
            await client.stop()


app = FastAPI(
    title="Reverde | Analytics",
    version="1.0.0",
    description=("Polyglot analytics service. Classifies incident photos with a CNN trained by the team "
                 "and predicts fire risk for Fire Risk; no external API is called. Use gateway Swagger for unified access."),
    lifespan=lifespan,
    openapi_url=None,
    docs_url=None,
    openapi_tags=[{"name": "Service connectivity", "description": "Instance identity and process health."},
                  {"name": "Fire photo analysis", "description": "Fire/no-fire classification of incident photos."},
                  {"name": "Incident photo checks",
                   "description": "Near-duplicate photos and reports of the same fire; no model needed."},
                  {"name": "Fire-risk prediction", "description": "Predicted fire risk for Fire Risk (contract C17)."}],
)


class ServiceIdentity(BaseModel):
    service: str = Field(examples=["analytics-service"])
    status: str = Field(examples=["UP"])
    message: str = Field(examples=["Hello from analytics-service"])
    port: int = Field(description="Actual listening port", examples=[8090])
    timestamp: datetime = Field(description="Response creation time in UTC")


class Health(BaseModel):
    status: str = Field(examples=["UP"])


@app.get("/hello", response_model=ServiceIdentity, tags=["Service connectivity"],
         summary="Identify a running analytics instance",
         description="Confirms routing and identifies which instance answered. Does not return domain analytics.")
def hello(request: Request) -> ServiceIdentity:
    return ServiceIdentity(service="analytics-service", status="UP", message="Hello from analytics-service",
                           port=request.scope["server"][1], timestamp=datetime.now(timezone.utc))


@app.get("/health", response_model=Health, tags=["Service connectivity"],
         summary="Check process health")
def health() -> Health:
    return Health(status="UP")


class CameraData(BaseModel):
    """What the camera wrote inside the file (EXIF). Hints only: it can be missing, removed or faked."""
    takenAt: str | None = Field(None, description="When the camera says the photo was taken (camera clock, "
                                                  "local time unless an offset is given)", examples=["2026-12-13T14:20:05"])
    cameraMake: str | None = Field(None, examples=["samsung"])
    cameraModel: str | None = Field(None, examples=["SM-A546B"])
    software: str | None = Field(None, description="Editing software, if the file was edited", examples=["GIMP 2.10"])
    latitude: float | None = None
    longitude: float | None = None
    hasCameraData: bool = Field(False, description="False is typical of internet images and screenshots")


class FireImageAnalysis(BaseModel):
    label: str = Field(description="Predicted class: FIRE or NO_FIRE (SMOKE if the model was trained with it)",
                       examples=["FIRE"])
    confidence: float = Field(description="Probability of the predicted label, 0 to 1. It describes the image "
                                          "content only, not whether the incident is genuine.", examples=[0.93])
    probabilities: dict[str, float] = Field(description="Probability of every class", examples=[{"FIRE": 0.93,
                                                                                               "NO_FIRE": 0.07}])
    modelVersion: str = Field(examples=["fire-cnn-v1"])
    analyzedAt: datetime = Field(description="When the analysis ran, in UTC (not when the photo was taken)")
    fingerprint: str = Field(description="Perceptual hash of the photo (see /photos/fingerprint), so Incident can "
                                         "find near-duplicate photos without a second call", examples=["c3a1e0f07c3c1e0f"])
    camera: CameraData = Field(description="Date, device and GPS written by the camera, for authenticity checks")


class ModelInfo(BaseModel):
    loaded: bool
    modelVersion: str | None = None
    classes: list[str] = []
    trainedAt: str | None = None
    metrics: dict = {}


def max_upload_bytes() -> int:
    return int(os.getenv("MAX_IMAGE_BYTES", str(10 * 1024 * 1024)))


def read_upload(image: UploadFile):
    """Read an uploaded photo and its camera data: 413 if too large, 400 if unreadable or not JPEG/PNG/WEBP."""
    limit = max_upload_bytes()
    content = image.file.read(limit + 1)
    if len(content) > limit:
        raise HTTPException(413, f"Image is larger than {limit // (1024 * 1024)} MB.")
    from PIL import Image, UnidentifiedImageError
    from fire_model import load_image
    try:
        with Image.open(io.BytesIO(content)) as probe:
            image_format = probe.format
            camera = camera_metadata(probe)
        if image_format not in ACCEPTED_FORMATS:
            raise HTTPException(400, f"Unsupported image format {image_format}; send JPEG, PNG or WEBP.")
        return load_image(io.BytesIO(content)), CameraData(**camera)
    except HTTPException:
        raise
    except (UnidentifiedImageError, OSError, Image.DecompressionBombError, ValueError):
        raise HTTPException(400, "The file is not a readable image.")


@app.post("/predict/fire-image", response_model=FireImageAnalysis, tags=["Fire photo analysis"],
          summary="Classify an incident photo as fire or no fire",
          description="multipart/form-data with one file field named `image` (JPEG, PNG or WEBP, max 10 MB). "
                      "Errors: 400 unreadable or unsupported image, 413 too large, 503 model not loaded. "
                      "The photo is not stored. Incident-service keeps the photo and decides what the result means.",
          responses={400: {"description": "Unreadable or unsupported image"}, 413: {"description": "Image too large"},
                     503: {"description": "Model not loaded"}})
def predict_fire_image(request: Request, image: UploadFile = File(...)) -> FireImageAnalysis:
    classifier = request.app.state.classifier
    if classifier is None:
        raise HTTPException(503, "The fire model is not loaded. Train it with training/train.py, then restart.")
    picture, camera = read_upload(image)
    result = classifier.predict(picture)
    return FireImageAnalysis(label=result.label, confidence=result.confidence, probabilities=result.probabilities,
                             modelVersion=classifier.model_version, analyzedAt=datetime.now(timezone.utc),
                             fingerprint=fingerprint(picture), camera=camera)


@app.get("/model-info", response_model=ModelInfo, tags=["Fire photo analysis"],
         summary="Show which fire model is loaded and its test results")
def model_info(request: Request) -> ModelInfo:
    classifier = request.app.state.classifier
    if classifier is None:
        return ModelInfo(loaded=False)
    from fire_model import label_for
    return ModelInfo(loaded=True, modelVersion=classifier.model_version,
                     classes=[label_for(c) for c in classifier.classes],
                     trainedAt=classifier.trained_at, metrics=classifier.metrics)


class PhotoFingerprint(BaseModel):
    fingerprint: str = Field(description="64-bit perceptual hash, 16 hex characters", examples=["c3a1e0f07c3c1e0f"])
    algorithm: str = Field(examples=["phash-64"])
    camera: CameraData = Field(description="Date, device and GPS written by the camera")


class FingerprintPair(BaseModel):
    first: str = Field(pattern=r"^[0-9a-fA-F]{16}$", examples=["c3a1e0f07c3c1e0f"])
    second: str = Field(pattern=r"^[0-9a-fA-F]{16}$", examples=["c3a1e0f07c3c1e1f"])


class FingerprintComparison(BaseModel):
    distance: int = Field(description="Differing bits: 0 identical look, 64 opposite", examples=[1])
    samePhoto: bool = Field(description=f"True when distance <= {SAME_PHOTO_MAX_DISTANCE}")


@app.post("/photos/fingerprint", response_model=PhotoFingerprint, tags=["Incident photo checks"],
          summary="Fingerprint a photo to detect near-duplicates",
          description="multipart/form-data, file field `image`. Returns a perceptual hash: re-saved, resized or "
                      "slightly edited copies of the same photo get nearly the same fingerprint. Works for any "
                      "photo, including damage photos without flames, and needs no trained model. "
                      "Errors: 400 unreadable image, 413 too large.")
def photo_fingerprint(image: UploadFile = File(...)) -> PhotoFingerprint:
    picture, camera = read_upload(image)
    return PhotoFingerprint(fingerprint=fingerprint(picture), algorithm="phash-64", camera=camera)


@app.post("/photos/compare", response_model=FingerprintComparison, tags=["Incident photo checks"],
          summary="Compare two photo fingerprints",
          description=f"Distance up to {SAME_PHOTO_MAX_DISTANCE} bits means the same photo (possibly re-saved or "
                      "resized). Incident can also compute this itself: Long.bitCount(a ^ b).")
def compare_fingerprints(pair: FingerprintPair) -> FingerprintComparison:
    distance = fingerprint_distance(pair.first, pair.second)
    return FingerprintComparison(distance=distance, samePhoto=distance <= SAME_PHOTO_MAX_DISTANCE)


class ReportLocation(BaseModel):
    id: int = Field(gt=0, description="Incident id")
    latitude: float = Field(ge=-90, le=90)
    longitude: float = Field(ge=-180, le=180)
    occurredAt: datetime | date = Field(description="Exact time (ISO date-time) or, like today's fireDate, a date",
                                        examples=["2026-11-30T14:20:00Z", "2026-11-30"])

    @field_validator("occurredAt", mode="before")
    @classmethod
    def keep_plain_dates_as_dates(cls, value):
        # Without this, "2026-11-30" would become midnight and be compared hour by hour.
        if isinstance(value, str) and len(value.strip()) == 10:
            return date.fromisoformat(value.strip())
        return value


class GroupingRequest(BaseModel):
    reports: list[ReportLocation] = Field(max_length=1000)
    maxDistanceKm: float = Field(2.0, gt=0, le=50, description="Reports further apart are different fires")
    maxHoursApart: float = Field(6.0, gt=0, le=72, description="Reports further apart in time are different fires")


class Point(BaseModel):
    latitude: float
    longitude: float


class FireGroup(BaseModel):
    groupId: int = Field(description="1 = largest group")
    incidentIds: list[int]
    size: int
    likelySameFire: bool = Field(description="True when two or more reports were grouped")
    center: Point = Field(description="Average position of the reports")
    maxSpreadKm: float = Field(description="Largest distance between two reports of the group")
    firstSeen: str
    lastSeen: str


class GroupingResult(BaseModel):
    groups: list[FireGroup]
    reportsInSharedGroups: int = Field(description="Reports that probably describe a fire reported more than once")
    maxDistanceKm: float
    maxHoursApart: float


def _sort_key(value: datetime | date) -> datetime:
    if isinstance(value, datetime):
        return value.replace(tzinfo=timezone.utc) if value.tzinfo is None else value.astimezone(timezone.utc)
    return datetime(value.year, value.month, value.day, tzinfo=timezone.utc)


@app.post("/incidents/group", response_model=GroupingResult, tags=["Incident photo checks"],
          summary="Group reports that probably describe the same fire",
          description="Reports are linked when they are within maxDistanceKm and maxHoursApart of each other; "
                      "linked reports form one group (so a spreading fire stays one group). With dates only, "
                      "reports on the same or neighbouring day can be linked. The officer decides whether to "
                      "merge: this only suggests. Errors: 400 duplicate ids, 422 invalid coordinates or settings.")
def group_incidents(body: GroupingRequest) -> GroupingResult:
    ids = [r.id for r in body.reports]
    if len(ids) != len(set(ids)):
        raise HTTPException(400, "Each incident id may appear only once.")
    reports = [Report(r.id, r.latitude, r.longitude, r.occurredAt) for r in body.reports]
    groups = []
    for number, members in enumerate(group_reports(reports, body.maxDistanceKm, body.maxHoursApart), start=1):
        times = sorted((m.occurred_at for m in members), key=_sort_key)
        spread = max((distance_km(a, b) for i, a in enumerate(members) for b in members[i + 1:]), default=0.0)
        groups.append(FireGroup(
            groupId=number, incidentIds=[m.id for m in members], size=len(members), likelySameFire=len(members) > 1,
            center=Point(latitude=round(sum(m.latitude for m in members) / len(members), 6),
                         longitude=round(sum(m.longitude for m in members) / len(members), 6)),
            maxSpreadKm=round(spread, 3), firstSeen=times[0].isoformat(), lastSeen=times[-1].isoformat()))
    return GroupingResult(groups=groups, reportsInSharedGroups=sum(g.size for g in groups if g.size > 1),
                          maxDistanceKm=body.maxDistanceKm, maxHoursApart=body.maxHoursApart)


class FireRiskFeatures(BaseModel):
    forestZoneId: int = Field(gt=0, examples=[4])
    latitude: Optional[float] = Field(default=None, ge=-90, le=90, examples=[36.8])
    longitude: Optional[float] = Field(default=None, ge=-180, le=180, examples=[8.7])
    temperatureCelsius: float = Field(ge=-100, le=100, examples=[38.5])
    humidityPercent: float = Field(ge=0, le=100, examples=[22.0])
    windSpeedKph: float = Field(ge=0, examples=[35.0])
    rainfallMm: float = Field(ge=0, examples=[0.0])
    recordedAt: datetime = Field(description="Observation time in UTC")


class FireRiskPrediction(BaseModel):
    riskScore: int = Field(ge=0, le=100, examples=[81])
    riskLevel: Literal["LOW", "MODERATE", "HIGH", "VERY_HIGH"]
    modelVersion: str = Field(examples=["rules-v1"])


@app.post("/predict/fire-risk", response_model=FireRiskPrediction, tags=["Fire-risk prediction"],
          summary="Predict the fire risk of a forest zone from its weather",
          description="Returns a 0-100 score. Fire Risk stores the assessment; Analytics stores nothing.")
def predict_fire_risk(features: FireRiskFeatures) -> FireRiskPrediction:
    score = risk_model.predict_score(features.temperatureCelsius, features.humidityPercent,
                                     features.windSpeedKph, features.rainfallMm)
    return FireRiskPrediction(riskScore=score, riskLevel=risk_model.level_for(score),
                              modelVersion=risk_model.MODEL_VERSION)


@app.get("/openapi.json", include_in_schema=False)
def openapi_document(request: Request):
    document = deepcopy(app.openapi())
    prefix = request.headers.get("x-forwarded-prefix", "")
    document["servers"] = [{"url": "/analytics" if prefix == "/analytics" else "/"}]
    return document


@app.get("/docs", include_in_schema=False)
def docs():
    from fastapi.openapi.docs import get_swagger_ui_html
    return get_swagger_ui_html(openapi_url="/openapi.json", title="Reverde | Analytics API")

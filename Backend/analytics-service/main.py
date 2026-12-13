"""Analytics connectivity API; domain analytics will be added by its owner."""
from contextlib import asynccontextmanager
from copy import deepcopy
from datetime import datetime, timezone
import os
from typing import Literal, Optional

from fastapi import FastAPI, Request
from pydantic import BaseModel, Field

import risk_model


@asynccontextmanager
async def lifespan(app: FastAPI):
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
    description=("Polyglot analytics service. Exposes connectivity, process health and the fire-risk prediction used by Fire Risk. "
                 "Business analytics and persistence are planned. Use gateway Swagger for unified access."),
    lifespan=lifespan,
    openapi_url=None,
    docs_url=None,
    openapi_tags=[{"name": "Service connectivity", "description": "Instance identity and process health."},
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

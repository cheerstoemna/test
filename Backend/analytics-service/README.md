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

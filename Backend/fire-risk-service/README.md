# Fire Risk Service

- Owner: Emna
- Port: 8082
- Run: start Eureka first, then run `mvnw.cmd spring-boot:run`
- Swagger UI: http://localhost:8082/swagger-ui/index.html
- Eureka: http://localhost:8761/ (FIRE-RISK-SERVICE)
- Gateway: http://localhost:18080/fire-risk/hello
- Centralized Swagger: http://localhost:18080/swagger-ui.html (Fire Risk & Weather)

The gateway removes the `/fire-risk` prefix and routes requests to this service through Eureka. For example, `/fire-risk/hello` is forwarded to `/hello` on port 8082. Domain CRUD endpoints are listed below and appear in the Fire Risk OpenAPI document.

## PostgreSQL

Fire Risk uses its own `fire_risk_db` database on the shared project PostgreSQL server at
`localhost:5432`. Initialize all databases from the repository root with
`./Backend/scripts/Initialize-Databases.ps1`. The local account remains `fire_risk` / `fire_risk_dev`;
`DB_URL`, `DB_USERNAME`, and `DB_PASSWORD` still override the connection.
Hibernate creates or updates the three tables with `ddl-auto: update`.
The previous dedicated `fire-risk-db` container/volume is retained only for rollback via
`--profile legacy-databases`; normal services use the shared server. Existing source records
must be backed up and transferred before changing a machine's populated 5433 database connection.

## CRUD endpoints

Each resource supports `POST`, `GET` collection, `GET /{id}`, `PUT /{id}`, and `DELETE /{id}`. Risk assessments also support the latest-by-zone lookup. Direct service paths use port 8082; the gateway prefix is `/fire-risk`. Weather and assessment writes require a positive `forestZoneId` and validate it through `forest-biodiversity-service` using Eureka.

| Resource | Direct path | Gateway path |
| --- | --- | --- |
| Weather records | `/weather-records` | `/fire-risk/weather-records` |
| Risk assessments | `/risk-assessments` | `/fire-risk/risk-assessments` |
| Latest risk assessment by zone | `/risk-assessments/latest?forestZoneId={id}` | `/fire-risk/risk-assessments/latest?forestZoneId={id}` |
| Risk thresholds | `/risk-thresholds` | `/fire-risk/risk-thresholds` |

A risk assessment can reference a weather row through `weatherRecordId`. The Fire Risk service stores only `forestZoneId`; it does not copy Biodiversity zone details. The existing `RiskLevel` values include `VERY_HIGH` (not `EXTREME`).

Weather record request:

```json
{
  "forestZoneId": 1,
  "temperatureCelsius": 31.5,
  "humidityPercent": 28,
  "windSpeedKph": 22,
  "rainfallMm": 0,
  "recordedAt": "2026-11-30T12:00:00Z"
}
```

Risk assessment request:

```json
{
  "forestZone": "North Ridge",
  "riskScore": 78,
  "riskLevel": "HIGH",
  "assessedAt": "2026-11-30T12:05:00Z",
  "weatherRecordId": 1
}
```

Threshold request:

```json
{
  "riskLevel": "HIGH",
  "minimumScore": 61,
  "maximumScore": 80
}
```

Supported risk levels are `LOW`, `MODERATE`, `HIGH`, and `VERY_HIGH`. Threshold scores range from 0 to 100; there can be one threshold per level. Scores and levels are currently supplied by the client; automatic risk calculation is not implemented yet.

## Inter-service contracts

- **C15 (provider to Incident):** `GET /risk-assessments/latest?forestZoneId={id}` returns the most recent assessment.
- **C16 (consumer of Biodiversity):** `GET /api/forest-zones/{id}` validates `forestZoneId` before saving weather records and assessments.
- **C17 (consumer of Analytics):** `POST /risk-assessments/calculate` with `{"weatherRecordId": 1}` asks Analytics for a score, saves a
  `RiskAssessment` and returns it with `source` (`ANALYTICS`, or `RULES` when Analytics is unavailable and the local rules are used).
  The level comes from the `RiskThreshold` rows, with default cut-offs (30/55/75) if none matches.

End-to-end check through the gateway: `Backend/scripts/Test-FireRisk.ps1`.

# ReVerde API contract by microservice

**Draft contract, based on the project domain diagrams, workflow documentation, checked-in service code, and current gateway routes.** This is a design reference, not a claim that every route below is implemented.

## How to read this contract

- **Current** lists routes present in checked-in source or observed in the running gateway.
- **Proposed** lists business routes needed to complete the documented domain. New routes and advanced features need implementation and OpenAPI updates.
- Each business service below has its basic CRUD surface and at least three advanced features.
- The project diagrams describe the domain fields/cardinalities as proposals. Where they conflict with the current implementation, this document calls out the mismatch.

The gateway adds a public prefix and strips it before forwarding. Client request: `POST /incidents/fire-incidents`. Service-local route: `POST /fire-incidents`. Internal service calls use Eureka service names and the service-local route, not the gateway.

| Service | Eureka name | Gateway prefix | Default port | Main database/domain |
|---|---|---|---:|---|
| Forest & Biodiversity | `FOREST-BIODIVERSITY-SERVICE` | `/forests` | 8081 | `forest_db`: zones, species, observations |
| Fire Risk & Weather | `FIRE-RISK-SERVICE` | `/fire-risk` | 8082 | `fire_risk_db`: weather, assessments, thresholds |
| Fire Incidents | `INCIDENT-SERVICE` | `/incidents` | 8083 | `incident_db`: incidents, damage assessments |
| Recovery & Reforestation | `RECOVERY-SERVICE` | `/recovery` | 8084 | `recovery_db`: projects, plantings |
| Volunteer Coordination | `VOLUNTEER-SERVICE` | `/volunteers` | 8085 | `volunteer_db`: volunteers, activities, registrations |
| Equipment & Resources | `RESOURCE-SERVICE` | `/resources` | 8086 | `resource_db`: categories, equipment, allocations |
| Analytics | `ANALYTICS-SERVICE` | `/analytics` | 8090 | Analytics API; current service has no domain database |

## Shared API conventions

- JSON request and response bodies; timestamps are ISO-8601 UTC (`2026-12-01T10:15:30Z`); dates are ISO dates (`2026-12-01`).
- Use `201 Created` for a new resource, `200 OK` for reads/updates, `204 No Content` for deletes, `400` for invalid input, `404` for missing owned records, `409` for domain conflicts, and `503` when a required downstream service is unavailable.
- Give each service ownership of its own database. Cross-service references are IDs, never cross-database foreign keys.
- Use the same identifier representation for a given owner everywhere. Recommended event representation is a string; JSON REST IDs can remain numbers where the source service uses `Long`.
- Protect writes with the selected JWT/role policy when gateway authentication is implemented. The architecture documentation proposes JWT, but current integration docs say enforcement is not delivered.

### Cross-service needs in dependency order

| Order | Consumer needs | Provider contract | Status |
|---:|---|---|---|
| 1 | Incident and Fire Risk need to validate/identify a forest zone; Recovery must preserve the same zone reference. | Forest `GET /zones/{zoneId}` | Proposed; Forest currently has only `/hello`. |
| 2 | Incident may attach current risk context; Analytics needs risk histories. | Fire Risk latest/search routes or `FireRiskAssessed` event | Advanced routes proposed; current CRUD exists but no canonical zone-ID query. |
| 3 | Recovery needs verified incident identity and zone to plan restoration. | Incident `IncidentVerified` event after commit; incident read API for reconciliation | Proposed; no publisher/consumer found. |
| 4 | Resource and Volunteer need to know whether the linked Recovery project exists and is usable. | Recovery `GET /projects/{projectId}` and project lifecycle events | Source has GET route; active Recovery process advertises only `/hello`; Resource's current endpoint and ID type do not match. |
| 5 | Recovery and Analytics need to reflect allocated equipment and volunteer participation. | Resource `ResourceAllocated`; Volunteer `VolunteerRegistered` events | Resource publisher exists but is disabled by default; no Recovery consumer. Volunteer event is proposed. |
| 6 | Analytics needs cross-domain facts without coupling to other databases. | Versioned domain events and/or stable read APIs from Forest, Fire Risk, Incident, Recovery, Volunteer, and Resource | Proposed; Analytics currently has no consumers. |

---

## 1. Forest & Biodiversity Service

**Domain from diagrams:** `ForestZone`, `Species`, `ForestSpecies` (zone/species association), `BiodiversityObservation`. A zone has many observations; species are linked to zones through `ForestSpecies`; observations identify a species and zone.

**Current code:** only `GET /hello`. No forest business CRUD is implemented. All endpoints in this section are proposed.

### Basic CRUD

| Resource | Contract |
|---|---|
| Forest zones | `GET/POST /zones`; `GET/PUT/DELETE /zones/{zoneId}`. Fields: `name`, `governorate`, `latitude`, `longitude`. |
| Species | `GET/POST /species`; `GET/PUT/DELETE /species/{speciesId}`. Fields from diagram: `commonName`, `scientificName`, `type`. |
| Zone species association | `GET/POST /zones/{zoneId}/species`; `GET/PUT/DELETE /zones/{zoneId}/species/{speciesId}`. Body: `{ "speciesId": 7 }`. |
| Biodiversity observations | `GET/POST /observations`; `GET/PUT/DELETE /observations/{observationId}`. Fields: `forestZoneId`, `speciesId`, `observedAt`, `notes`. |

Example observation body:

```json
{ "forestZoneId": 42, "speciesId": 7, "observedAt": "2026-12-01T10:15:30Z", "notes": "Three young Aleppo pines observed" }
```

### Advanced features

1. **Zone species inventory:** `GET /zones/{zoneId}/species` returns linked species and association data; validate both IDs belong to this service.
2. **Observation search:** `GET /observations?forestZoneId=&speciesId=&from=&to=&page=&size=` with stable pagination and date filtering.
3. **Biodiversity summary:** `GET /zones/{zoneId}/biodiversity-summary?from=&to=` returns distinct species observed, observation counts per species, and latest observation times. This is derived from owned observations, not data fetched from another DB.
4. **Cross-service zone lookup:** `GET /zones/{zoneId}` is the required read contract for Incident and Fire Risk to validate/reference a zone. Return 404 for an unknown zone.

**Contract decisions needed:** define whether a zone has a status and boundary geometry; the conceptual class diagram only lists point latitude/longitude. Decide species conservation fields before adding endangered-species alerts; those fields are not in the supplied class model.

---

## 2. Fire Risk & Weather Service

**Domain from diagram:** `WeatherRecord`, `RiskAssessment`, `RiskThreshold`, `RiskLevel` (`LOW`, `MODERATE`, `HIGH`, `VERY_HIGH`). Weather in a forest zone informs assessments; thresholds map score ranges to levels.

**Current code:** CRUD exists for all three resources. Weather and assessment DTOs currently use a free-text `forestZone`; assessments accept a client-supplied score and optional `weatherRecordId`.

### Basic CRUD

| Resource | Contract |
|---|---|
| Weather records | `GET/POST /weather-records`; `GET/PUT/DELETE /weather-records/{id}`. Current fields: `forestZone`, `temperatureCelsius`, `humidityPercent`, `windSpeedKph`, `rainfallMm`, `recordedAt`. |
| Risk assessments | `GET/POST /risk-assessments`; `GET/PUT/DELETE /risk-assessments/{id}`. Current fields: `forestZone`, `riskScore` (0–100), `riskLevel`, `assessedAt`, optional `weatherRecordId`. |
| Risk thresholds | `GET/POST /risk-thresholds`; `GET/PUT/DELETE /risk-thresholds/{id}`. Fields: `riskLevel`, `minimumScore`, `maximumScore`; one threshold per level and minimum must not exceed maximum. |

Example weather record:

```json
{ "forestZone": "Jebel Serj", "temperatureCelsius": 34.5, "humidityPercent": 18, "windSpeedKph": 27, "rainfallMm": 0, "recordedAt": "2026-12-01T10:15:30Z" }
```

### Advanced features

1. **Risk calculation:** `POST /risk-assessments/calculate` with `{ "forestZoneId": 42, "weatherRecordId": 51 }`; service loads weather, applies a documented/versioned scoring rule and thresholds, then persists and returns the assessment. The scoring formula must be agreed by the project; it is not specified in current code.
2. **Latest assessment:** `GET /risk-assessments/latest?forestZoneId=42` returns the newest assessment for a zone, or `404 Not Found` when no assessment exists.
3. **Risk trend:** `GET /risk-assessments/trends?forestZoneId=42&from=&to=&bucket=day` returns score/level over time for map and dashboard views.
4. **Risk alert event:** publish `FireRiskAssessed` when a new assessment crosses a configured severity threshold; include `eventId`, `occurredAt`, `forestZoneId`, `riskScore`, and `riskLevel`.

**Contract gap:** replace or supplement `forestZone` with canonical `forestZoneId`, and define a search/latest query before Incident or Analytics integrates. The documented synchronous workflow says a risk lookup is optional; no service-to-service caller exists currently.

---

## 3. Fire Incident Service

**Domain from diagram:** `FireIncident`, `DamageAssessment`, `IncidentStatus` (`REPORTED`, `VERIFIED`, `CLOSED`). A fire incident belongs to a forest zone, can have many assessments, and may lead to recovery.

**Current code:** incident and assessment CRUD are implemented. Incident creation validates ID/date/coordinates locally but does not yet call Forest to verify that the zone exists.

### Basic CRUD

| Resource | Contract |
|---|---|
| Fire incidents | `GET/POST /fire-incidents`; `GET/PUT/DELETE /fire-incidents/{id}`. Create/update fields: `forestZoneId` (positive integer), `fireDate` (not future), `latitude` (-90..90), `longitude` (-180..180). New incidents start `REPORTED`. |
| Incident status | `PATCH /fire-incidents/{id}/status`, body `{ "status": "VERIFIED" }`. Allowed values: `REPORTED`, `VERIFIED`, `CLOSED`. |
| Damage assessments | `GET/POST /damage-assessments`; `GET/PUT/DELETE /damage-assessments/{id}`. Fields: `incidentId`, `burnedAreaHa`, `severity`, `notes`. |
| Assessments for incident | `GET /fire-incidents/{id}/damage-assessments`. |

Example incident:

```json
{ "forestZoneId": 42, "fireDate": "2026-11-30", "latitude": 36.8, "longitude": 9.5 }
```

### Advanced features

1. **Forest-zone validation:** before saving, call `http://forest-biodiversity-service/zones/{forestZoneId}` via Eureka. A downstream 404 becomes an incident validation 404; timeout/unavailable dependency becomes 503.
2. **Verified workflow:** enforce allowed transitions (`REPORTED → VERIFIED → CLOSED`) and audit who changed status and when. Current code exposes status patching but should guard transitions and record an audit trail.
3. **Impact summary:** `GET /fire-incidents/{id}/impact` aggregates assessment count, total burned hectares, and the highest reported severity.
4. **Incident events:** publish `IncidentReported` on create and `IncidentVerified` after the VERIFIED transaction commits. `IncidentVerified` should carry `eventId`, `occurredAt`, `incidentId`, and `forestZoneId`; Recovery is the documented consumer. Duplicate deliveries must be safe.

**Optional integration:** Fire Risk can provide risk context at report time, but its current contract lacks a canonical zone ID lookup. Do not make that dependency mandatory until both teams agree the request and failure behavior.

---

## 4. Recovery & Reforestation Service

**Domain from diagram:** `RecoveryProject`, `PlantingRecord`; projects relate to an incident, contain plantings, and support activities and resource allocations. The checked-in implementation uses UUID project IDs, string incident/zone references, and statuses `PLANNED`, `IN_PROGRESS`, `COMPLETED`, `CANCELLED`.

**Current source:** `POST/GET /projects`, `GET /projects/{projectId}`, `PATCH /projects/{projectId}/status`, `POST/GET /projects/{projectId}/plantings`. **Live runtime check:** its gateway OpenAPI currently shows only `/hello`; restart/rebuild the active Recovery process before assuming its source routes are running.

### Basic CRUD

| Resource | Contract |
|---|---|
| Recovery projects | Current: `POST/GET /projects`, `GET /projects/{projectId}`, `PATCH /projects/{projectId}/status`. Add `PUT /projects/{projectId}` and `DELETE /projects/{projectId}` for complete CRUD, with deletion blocked when referenced by activities/allocations. |
| Planting records | Current: `POST/GET /projects/{projectId}/plantings`. Add `GET/PUT/DELETE /projects/{projectId}/plantings/{plantingId}` to complete CRUD. Fields from current DTO/diagram: `speciesId`, `quantity`, `plantedOn`, optional `latitude`, `longitude`, `notes`. |

Project create body in checked-in code: `incidentId`, `forestZoneId`, `name`, `description`, `plannedStartDate`, `targetCompletionDate`. Example:

```json
{ "incidentId": "1", "forestZoneId": "42", "name": "Jebel Serj restoration", "description": "Restore burned north slope", "plannedStartDate": "2026-12-15", "targetCompletionDate": "2027-03-31" }
```

### Advanced features

1. **Incident-driven project planning:** consume `IncidentVerified` after incident commit; record the incident reference and provide an idempotent way to create/link a project. Project creation remains owned by Recovery.
2. **Project lifecycle and progress:** validate status transitions and expose `GET /projects/{projectId}/progress` with planting totals by species/date and target progress. Add explicit planting targets (for example target trees/species) before returning a percentage; the current project DTO has no target field.
3. **Planting progress reporting:** `GET /projects/{projectId}/plantings/summary?from=&to=` aggregates planted quantity by species and period; validate that the project exists.
4. **Project collaboration references:** expose project activity/allocation summaries or consume `ResourceAllocated` and volunteer registration events, keyed by the Recovery project ID. Recovery stores references/status summaries, not Volunteer or Resource-owned records.

**Contract mismatch to resolve:** Resource currently treats project IDs as `Long` and calls `/api/recovery-projects/{id}`. Recovery uses UUID IDs and `/projects/{projectId}`. Align Resource storage, REST body, and event fields to Recovery's UUID (serialized as a string) before enabling project validation or consuming resource events.

---

## 5. Volunteer Coordination Service

**Domain from diagram:** `Volunteer`, `Activity`, `Registration`; registrations associate a volunteer with an activity and record whether they attended. Activity has a name/date and supports a Recovery project.

**Current code:** only `GET /hello`. All business routes below are proposed.

### Basic CRUD

| Resource | Contract |
|---|---|
| Volunteers | `GET/POST /volunteers`; `GET/PUT/DELETE /volunteers/{volunteerId}`. Diagram fields: `name`, `email`, `availability`. Email should be unique. |
| Activities | `GET/POST /activities`; `GET/PUT/DELETE /activities/{activityId}`. Fields: `name`, `date`, and `recoveryProjectId` (external Recovery reference). |
| Registrations | `GET/POST /registrations`; `GET/PUT/DELETE /registrations/{registrationId}`. Fields: `volunteerId`, `activityId`, `attended`. Enforce one registration per volunteer/activity pair. |

### Advanced features

1. **Register for an activity:** `POST /activities/{activityId}/registrations` with `{ "volunteerId": 12 }`; check activity date, duplicate registration, volunteer availability, and optionally Recovery project existence.
2. **Attendance check-in:** `PATCH /registrations/{registrationId}/attendance` with `{ "attended": true }`; retain attendance timestamp and prevent conflicting changes after an activity is closed.
3. **Activity roster and capacity:** `GET /activities/{activityId}/roster`; add an agreed `capacity` field and support a waitlist when full. Capacity is an extension beyond the current class diagram.
4. **Volunteer availability/search:** `GET /volunteers/available?date=&recoveryProjectId=` and `GET /volunteers/{id}/activity-history`; prevent overlapping confirmed activities.
5. **Registration event:** publish `VolunteerRegistered` after the registration transaction commits, including event ID, volunteer ID, activity ID, recovery project ID, and timestamp.

**Contract decision needed:** the conceptual diagram assigns Activity to Volunteer while RecoveryProject supports activities. Keep Activity/Registration owned by Volunteer and store `recoveryProjectId` as an external reference; agree whether Recovery validates it synchronously or provides an event-driven project cache.

---

## 6. Equipment & Resources Service

**Domain from diagram and current README:** `ResourceCategory`, `Equipment`, `ResourceAllocation`. Equipment belongs to a category; allocations reference a recovery project.

**Current code:** full CRUD/search exists, including stock adjustment, lifecycle endpoints, and reports.

### Basic CRUD

| Resource | Contract |
|---|---|
| Categories | `GET/POST /api/resource-categories`; `GET/PUT/DELETE /api/resource-categories/{id}`. Category cannot be deleted while equipment uses it. |
| Equipment | `GET/POST /api/equipment`; `GET/PUT/DELETE /api/equipment/{id}`. Current fields include category, name, description, quantity, minimum stock, condition, location, and version. |
| Allocations | `GET/POST /api/resource-allocations`; `GET/PUT/DELETE /api/resource-allocations/{id}`. Current body: `equipmentId`, optional `recoveryProjectId`, `quantity`, optional `allocatedOn`, `notes`. |

### Advanced features

1. **Atomic stock reservation:** allocation locks/checks stock and creates the allocation in one transaction; insufficient stock returns 409 with available/requested quantities. Conditions `NEEDS_REPAIR` and `OUT_OF_SERVICE` cannot be allocated.
2. **Allocation lifecycle:** `POST /api/resource-allocations/{id}/return` and `/cancel` release reserved stock; closed allocations cannot be edited/deleted as if active.
3. **Stock adjustments and low-stock alerts:** `PATCH /api/equipment/{id}/stock` with `{ "delta": 5 }`; `GET /api/equipment/low-stock`; publish `LowStockDetected` when quantity crosses the threshold.
4. **Inventory statistics/search:** `GET /api/equipment/stats`; searchable/paginated `GET /api/equipment?categoryId=&condition=&location=&lowStock=&page=&size=`.
5. **Recovery project validation:** optional lookup before allocating. Current integration is disabled by default and currently mismatched: see Recovery section. Align endpoint and ID first.
6. **ResourceAllocated event:** publish after DB commit so Recovery can update its project resource summary. Current publisher exists, but messaging is disabled by default and no Recovery consumer was found.

---

## 7. Analytics Service

**Current code:** FastAPI service with `GET /hello` and `GET /health`; no business entities, CRUD, or message consumers are implemented. The architecture describes it as a technology-diversity/demonstration service. The following is a proposed useful API for that service, based on the project’s cross-domain workflows.

### Basic CRUD

Do not make source domain data writable from Analytics. Use CRUD for saved report definitions:

| Resource | Contract |
|---|---|
| Report definitions | `GET/POST /reports`; `GET/PUT/DELETE /reports/{reportId}`. Fields: `name`, `type`, `filters`, `timeRange`, `ownerId`, `createdAt`. Supported report types must be enumerated and validated. |
| Report runs (optional stored snapshots) | `GET/POST /reports/{reportId}/runs`; `GET /reports/{reportId}/runs/{runId}`. Treat each run as immutable; rerun by creating a new run. |

### Advanced features

1. **Fire/incident trend report:** `GET /reports/incident-trends?from=&to=&zoneId=` returns counts, burned area, and severity breakdown, sourced from owned analytics projections/events.
2. **Fire-risk hotspots:** `GET /reports/risk-hotspots?asOf=&governorate=` aggregates latest Fire Risk assessments by zone; define a stable zone ID and freshness timestamp.
3. **Recovery progress:** `GET /reports/recovery-progress?from=&to=&zoneId=` summarizes projects, planting totals, and progress from Recovery events/projections.
4. **Scheduled/exportable reports:** `POST /reports/{reportId}/runs` can execute a saved definition; support CSV/JSON export and status (`QUEUED`, `RUNNING`, `COMPLETED`, `FAILED`) if asynchronous processing is needed.

**Data contract:** consume versioned events or explicitly call public APIs; never query another microservice’s database directly. Minimum event sources to agree are `IncidentVerified`, `FireRiskAssessed`, `RecoveryProjectCreated`/progress, `VolunteerRegistered`, and `ResourceAllocated`. Include event IDs, schema versions, UTC timestamps, and idempotent processing.

---

## Ordered implementation and dependency plan

1. **Forest first:** implement zones and species CRUD plus `GET /zones/{zoneId}`; choose canonical `forestZoneId` format.
2. **Fire Risk next:** add `forestZoneId`, calculation/latest/trend contracts and document the score formula. Keep current weather/threshold CRUD.
3. **Incident:** retain CRUD; validate zone through Forest; implement state transition rules and commit-safe events.
4. **Recovery:** bring source routes up in the active service; complete project/planting CRUD; consume `IncidentVerified`; standardize external ID fields.
5. **Resources:** fix Recovery endpoint/UUID mismatch, then enable optional project validation and publish `ResourceAllocated`.
6. **Volunteers:** implement Volunteer/Activity/Registration CRUD; agree Activity ownership/link to Recovery; add roster/attendance features and events.
7. **Analytics:** create projections from agreed versioned events, then expose report-definition CRUD and advanced reports.

## Current implementation/runtime gaps to keep visible

| Service | Checked-in implementation | Runtime gateway observation (1 Dec 2026) |
|---|---|---|
| Forest | `/hello` only | `/hello` only |
| Fire Risk | Weather/risk/threshold CRUD | Business routes available |
| Incidents | Incident/assessment CRUD | Business routes available after service restart |
| Recovery | Project/planting routes in source | Only `/hello`; restart/rebuild service |
| Volunteers | `/hello` only | `/hello` only |
| Resources | Categories/equipment/allocation APIs | Business routes available |
| Analytics | `/hello`, `/health` | `/hello`, `/health` |

Portable snapshots under `documentation/openapi/` are stale for several services. Regenerate from the running stack with `Backend/scripts/Export-OpenApi.ps1 -Gateway http://localhost:18080` after starting/rebuilding services. Runtime OpenAPI should match source before clients integrate.

## Project references

- [Gateway and client integration guide](gateway-and-clients.md)
- [Whole-domain class diagram](presentation/diagramme-classe.html)
- [Domain ownership and cross-service IDs](presentation/diagramme-classe-domaine.html)
- [Synchronous workflow proposals](presentation/communication-synchrone.html)
- [Asynchronous workflow proposals](presentation/async-communication.html)
- [Resource service API details](../Backend/resource-service/README.md)
- [Recovery service routes and data model](../Backend/recovery-service/README.md)
- [Incident service routes and data model](../Backend/incident-service/README.md)

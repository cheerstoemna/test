# Incident service: PostgreSQL and Docker

## Synchronous service communication

The web and mobile report forms load named forest-zone choices from `GET /api/forest-zones`
on Incident, which calls Biodiversity through OpenFeign. `GET /api/incidents/{id}/context`
returns the live zone name alongside the fire date/location for Recovery. The compact summary
remains local; zone names are not copied into the incident database.

Incident now validates forest-zone IDs with `forest-biodiversity-service` using OpenFeign,
Eureka and Spring Cloud LoadBalancer before creating an incident or changing its zone.
Forest must be reachable for those writes. Local reads and status changes do not call Forest.
Read-only `GET /api/incidents/{id}`, `GET /api/incidents?forestZoneId={id}&status=VERIFIED`,
and `GET /api/incidents/{id}/damage-assessments` serve Biodiversity and Recovery.
Existing CRUD paths remain available. See the [communication contract](../../documentation/contracts/incident-forest-recovery-contract.md)
for payloads, failure handling and the Postman demonstration. Analytics is deferred.

Owner: Ela. Database: PostgreSQL 16, incident_db. Only the two entity tables are created;
there is no Flyway/history table.

## Start

Docker Desktop must be running. From the repository root in PowerShell:

```powershell
./Backend/incident-service/database/start-postgres.ps1
```

The script generates local passwords under ignored `Backend/.runtime/incident-postgres/` and
starts the project PostgreSQL server from `Backend/docker-compose.yml`, provisions the
separate `incident_db` database owned by `incident_app`, and starts pgAdmin and the Docker incident service. It never recreates
existing passwords or removes volumes. Credentials for a local IntelliJ run are written to
`%USERPROFILE%/.reverde/incident-db.properties`. The previous MariaDB connection file is
preserved as `incident-db.properties.mariadb-backup`.

For only PostgreSQL and pgAdmin, use `-DatabaseOnly`, reload Maven, then run IncidentApplication
in IntelliJ. Native service default remains 8083. The Docker service uses 18083 to avoid that port.
Stop the old MariaDB-backed incident instance before using the gateway, so traffic doesn't reach
both the old database and the new one. Eureka remains on the host at localhost:8761.
The container contacts it via host.docker.internal and advertises localhost:18083 for the host gateway.

## Connections

| Component | Address |
|---|---|
| Docker PostgreSQL from Windows/desktop pgAdmin | 127.0.0.1:5432 |
| Database | incident_db |
| Application/database user | incident_app |
| Application password | Backend/.runtime/incident-postgres/app-password.txt |
| Browser pgAdmin | http://localhost:5050 |
| pgAdmin login | ela@example.com |
| pgAdmin login password | Backend/.runtime/incident-postgres/pgadmin-password.txt |
| Docker incident Swagger | http://localhost:18083/swagger-ui/index.html |
| Docker incidents API | http://localhost:18083/fire-incidents |
| Docker damage API | http://localhost:18083/damage-assessments |

The preconfigured server inside browser pgAdmin uses host `host.docker.internal`, port 5432, and user
incident_app. Enter the database password from app-password.txt when opening that server.
Desktop pgAdmin instead connects to 127.0.0.1:5432. For an existing desktop connection,
open Properties > Connection and change the port from 5433 to 5432. Never commit any generated passwords.

The separate Windows PostgreSQL service is stopped and configured for manual startup so it
does not occupy 5432. Keep it stopped while the project Docker server uses that port.
`resource_db`, `recovery_db`, and `incident_db` are distinct databases on this same server;
each service still connects to its own database. The incident password is independent of
the other services and of the pgAdmin login password.

The previous PostgreSQL 18 container on 5433 is stopped, with its volume retained as a
backup. It is available only through the `legacy-database` profile in `compose.incident.yml`
and is not started by normal commands. Private migration backups are under
`Backend/.runtime/incident-postgres/`. Do not start the old service as an active incident database.

## Tables

`fire_incidents` and `damage_assessments` are created by schema.sql using PostgreSQL identity
columns. Hibernate validates the tables. Existing rows are not dropped on startup.
The assessment incident_id foreign key stays within this database; forest_zone_id is an external
service reference, without a cross-database foreign key. Future structural changes require
explicit SQL changes because no migration-history framework is enabled.

`incident_events` is the history of each incident (`GET /fire-incidents/{id}/history`, oldest first): reported,
edited (with what changed), verified, closed, photo added or analysed again, assessment added, edited or removed,
with the user who did it (from the login) and the time. It is written in the same transaction as the change, and
deleted with the incident. Incidents reported before it existed start with their first later change.

## Fire risk (from fire-risk-service, officers only)

incident-service calls Fire Risk's `GET /risk-assessments/latest?forestZoneId=` through Eureka (OpenFeign,
1 s connect / 2 s read timeout, answers cached 3 minutes per zone) and exposes it to OFFICER and ADMIN:

- `GET /fire-incidents/{id}/fire-risk`: the zone's newest assessment judged against the fire date:
  `AVAILABLE`, `STALE` (assessed more than 3 days before the fire), `NO_ASSESSMENT` (Fire Risk 404) or `UNAVAILABLE`.
- `GET /fire-incidents/fire-risk?forestZoneIds=1,2`: current risk of several zones, for the list badges and the
  "Highest fire risk first" sort.
- When a fire is reported, the zone's risk at that moment is saved in the history (`FIRE_RISK_AT_REPORT`, hidden from reporters).

Fire Risk is optional context: if it is down, these answer `UNAVAILABLE` and reporting, verifying and listing still work.

## MariaDB data transfer

The old XAMPP database remains unchanged as a fallback. To transfer records once into an EMPTY
PostgreSQL target (after starting the database):

```powershell
python Backend/incident-service/database/migrate-xampp-to-postgres.py
```

This exports a private timestamped JSON backup, imports both tables in a PostgreSQL transaction,
preserves IDs, and advances identity sequences. It refuses to overwrite a nonempty target.
Do not rerun it after the initial migration. XAMPP must be running only for the export.
PostgreSQL is the active application database after setup.

## Verify

From Backend/incident-service:

```powershell
./mvnw.cmd clean test
$env:INCIDENT_POSTGRES_TEST='true'
./mvnw.cmd '-Dtest=PostgresPersistenceIT' test
```

Default tests use H2 PostgreSQL mode; live tests use the real PostgreSQL connection and roll
back test records. Database checks cover IDs, entity reload, enum storage, foreign keys, and
nonnegative burned area. CRUD controller documentation tests target the current API, not /hello.

Docker commands from the repository root:

```powershell
docker compose -f Backend/compose.incident.yml ps
docker compose -f Backend/docker-compose.yml ps resource-db
docker compose -f Backend/compose.incident.yml logs --tail 100 incident-service
docker compose -f Backend/compose.incident.yml stop
docker compose -f Backend/docker-compose.yml up -d --wait resource-db
docker compose -f Backend/compose.incident.yml up -d
```

Persistent named volumes keep the database and pgAdmin settings across restarts. Do not use
`down -v` unless you intentionally want to delete that data.

# Reverde backend

Six Spring Boot business services, FastAPI analytics, Eureka, and a shared API Gateway.
Set JAVA_HOME to an installed JDK 17+; analytics requires Python 3.10+. Docker Desktop runs the PostgreSQL
server for all six business databases (`docker-compose.yml`). Each service retains its own database.

```powershell
./run-all.bat -InstallPython
./test-all.ps1
./stop-all.bat
```

Swagger: http://localhost:18080/swagger-ui.html. Eureka: http://localhost:8761.
The launcher calls `scripts/Initialize-Databases.ps1`, which starts `resource-db` and provisions
`forest_db`, `fire_risk_db`, `incident_db`, `recovery_db`, `volunteer_db`, `resource_db`, and `auth_db` on 5432.
Pass `-SkipDatabase` only if those databases and credentials are already configured.
`stop-all.bat` leaves the database running; stop it with `docker compose stop`.
The launcher refuses occupied ports and records owned processes/logs under ignored `.runtime/`.
Stop IDE instances through IntelliJ. All seven services register with Eureka.

All six business services have persistence and domain endpoints. Forest and Volunteer provide
web/mobile workspaces; Resources and Incidents provide web/mobile CRUD workflows; Fire Risk
provides web CRUD; Recovery provides project/planting endpoints and its web workspace.
RabbitMQ consumers and Config Server remain planned.

## Login (auth-service, port 8087)

`auth-service` stores accounts (BCrypt-hashed passwords) and issues signed tokens (JWT) at `/auth/login`.
The gateway checks the token **only on `/incidents/**`** (except `/incidents/hello` and its API docs); every other
route works exactly as before. With a valid token it passes the user to the service as `X-User-Id`, `X-User-Name`
and `X-User-Role`, and it removes those headers from every client request on every route, so they cannot be faked.
Calls between services go through Eureka directly and need no token. Another team's route can opt in later by adding
its prefix to `reverde.auth.protected-paths` in the gateway. `JWT_SECRET` must be the same in auth-service and the
gateway. See [auth-service/README.md](auth-service/README.md).

See [the integration guide](../documentation/gateway-and-clients.md).

## Shared local PostgreSQL server

Use `./scripts/Initialize-Databases.ps1` to prepare the six databases independently of the launcher.
It preserves existing databases, records, and passwords. Incident credentials are stored in ignored
`.runtime/incident-postgres/` and `%USERPROFILE%/.reverde/incident-db.properties`.
Normal local connections all use `localhost:5432` with distinct database names. The previous
Fire Risk container is available only through the `legacy-databases` Compose profile for rollback;
its volume is retained. Avoid `docker compose down -v`, which removes database storage.
`recovery-service/docker-compose.yml` remains an optional standalone deployment, not the default shared setup.

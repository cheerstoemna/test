# Auth Service

- Owner: Ela
- Port: 8087 · Eureka name `AUTH-SERVICE` · Gateway prefix `/auth`
- Database: `auth_db` on the shared PostgreSQL server (`AUTH_DB_URL`, `AUTH_DB_USER`, `AUTH_DB_PASSWORD`)
- Swagger: http://localhost:8087/swagger-ui.html, or "Accounts & Login" in the gateway's Swagger

## What it does

| Endpoint | Who | What |
| --- | --- | --- |
| `POST /register` | anyone | creates a **REPORTER** account and logs in (the role cannot be chosen) |
| `POST /login` | anyone | returns `{ token, expiresAt, user }`; wrong email or password: 401 |
| `GET /me`, `PUT /me/password` | logged in | own account, change password |
| `GET /users`, `POST /users`, `PATCH /users/{id}/role` | ADMIN | list accounts, create officers, change roles |

Send the token as `Authorization: Bearer <token>`. It is a JWT signed with `JWT_SECRET` (shared with the
gateway only) and contains the user id, name and role; it expires after `TOKEN_HOURS` (default 8).
A role change applies at that user's next login. Passwords are stored as BCrypt hashes, never in clear.

## Roles

- **REPORTER**: reports fires, sees and photographs only their own reports, edits them while still REPORTED.
- **OFFICER**: sees every report, verifies, closes, deletes, records damage assessments, re-analyses photos.
- **ADMIN**: everything an officer does, plus managing accounts.

The rules are enforced by incident-service (`security/IncidentAccess.java`); the apps only hide the buttons.

## First administrator

At startup, if there is no ADMIN yet, one is created from `ADMIN_EMAIL` / `ADMIN_PASSWORD`. The development
defaults are in `src/main/resources/application.yml`; change the password after the first login and set real
values (and a long random `JWT_SECRET`) anywhere other than a developer machine.

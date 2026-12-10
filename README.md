# Nexus SCM Cloud — Backend

## Stack
- Java 21, Spring Boot 3.5.3, Maven Multi-Module (20 reactor projects)
- PostgreSQL + Flyway (`V1`–`V3`)
- Spring Security (JWT access tokens + SHA-256 refresh token rotation + account lockout + `@PreAuthorize` RBAC)
- Spring Data JPA with `TenantContext` logical isolation and `PESSIMISTIC_WRITE` stock reservation locking
- SpringDoc OpenAPI (`/swagger-ui.html`, `/v3/api-docs`)

## Commands
```bash
mvn test
mvn -pl platform-app -am clean package
```
Note: `TenantIsolationIntegrationTest` uses Testcontainers (`postgres:16-alpine`) and requires a running Docker daemon.

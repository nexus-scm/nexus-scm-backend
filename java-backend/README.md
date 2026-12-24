# Nexus SCM Cloud — Java 21 / Spring Boot 3.4 Backend

Standalone multi-tenant enterprise Supply Chain Management backend matching the full `/api/v1` contract across all 18 domain modules, 39 PostgreSQL tables, Flyway migrations, Transactional Outbox + Apache Kafka, SSE Live Ops, RF Pack-Ship Station, DOM Split, FEFO Lots, Blind Cycle Counts, Kahn DAG workflow validation, and HMAC webhooks with SSRF protection.

## Requirements
- **Java 21** (Eclipse Temurin / OpenJDK 21)
- **Maven 3.9+**
- **PostgreSQL 16** (or Docker)
- **Redis 7** & **Apache Kafka 3.8 (KRaft)** (optional when running with `KAFKA_ENABLED=false`)

## Run with Docker Compose (Recommended)
```bash
cd java-backend
docker compose up --build
```
Services started:
- API & Swagger UI: `http://localhost:8080/swagger-ui/index.html`
- OpenAPI JSON: `http://localhost:8080/openapi.json`
- Health: `http://localhost:8080/health/live`, `http://localhost:8080/health/ready`
- Actuator Prometheus: `http://localhost:8080/actuator/prometheus`
- PostgreSQL 16: `localhost:5432`
- Redis 7: `localhost:6379`
- Apache Kafka (KRaft): `localhost:9092`

## Run Locally with Maven
```bash
cd java-backend
cp .env.example .env
# Export env vars from .env, ensure PostgreSQL is running, then:
mvn spring-boot:run
```

## Run Tests
```bash
cd java-backend
mvn test
```

## Demo Credentials (seeded idempotently with password `password123`)
- Platform Super Admin: `superadmin@nexus.io`
- Client Tenant Admin: `admin@acme.io`
- VP Supply Chain: `vp@acme.io`
- Warehouse Manager (scoped to `wh-east-01`): `whm@acme.io`
- Inventory Controller: `inv@acme.io`

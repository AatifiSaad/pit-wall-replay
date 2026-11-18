# Pit Wall Replay

Pit Wall Replay is a Formula 1-inspired telemetry dashboard and REST API. It
shows what a race engineer knew when they called a car into the pits and how
the replay changes when delayed telemetry arrives.

## Run locally

Requires Java 21, Maven, and Docker Desktop running Linux containers.
From the project root in PowerShell:

```powershell
docker compose up -d --wait postgres
mvn.cmd spring-boot:run
```

Open http://localhost:8080/ in your browser.

1. Click **Record pit call**. Both views show 35% peak braking.
2. Click **Deliver late sample**. The completed replay rises to 95% while
   the saved view stays at 35%.
3. Reload the page using the same URL to reopen the replay. The replay also
   survives restarting Spring Boot and PostgreSQL.

## How it works

Telemetry has a race event time and a database-assigned arrival order.
A pit call saves an arrival cutoff. The original view applies that cutoff,
and the completed replay includes later arrivals with eligible event times.
Ingestion and pit-call creation use the same PostgreSQL row lock per car.
Identical retries reuse the original sample. Changed retries return HTTP 409.

## Tests

```powershell
mvn.cmd test
```

The integration tests use Testcontainers to run against PostgreSQL. They
cover delayed samples, duplicate and conflicting retries, car isolation,
and invalid input.

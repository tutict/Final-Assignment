# Development Startup Scripts

Run these scripts from the repository root.

## Local MySQL credentials

Local startup does not supply a fixed MySQL password. Set `DB_PASSWORD` or
`SPRING_DATASOURCE_PASSWORD` explicitly. After a local account rotation, the
ignored `.secrets/local-mysql/password` file can supply credentials for `root`
on `localhost` / `127.0.0.1` / `::1`, port 3306. The startup scripts load this
file automatically; explicit environment values are preserved. It is never
loaded for a remote host, another port or another account.

For manual Maven startup on Windows, run `& .\scripts\use-local-mysql.ps1 -RequireCredential`
in the same PowerShell session first. For POSIX shells, source
`scripts/use-local-mysql.sh` and call `load_local_mysql_environment "$PWD"`.
Keep credential files outside Git and never paste their contents into logs or reports.
Docker validation uses the separate `scripts/start-spring-verification.ps1`
fixture credential; it does not use the live local administrator password.

## Main Startup

Windows:

```bat
scripts\start-all.bat
```

Linux / macOS:

```sh
sh scripts/start-all.sh
```

The full startup flow:

1. Prompts you to choose a **backend** implementation and a **frontend** app.
2. Starts local dependencies (`scripts\dev-compose.yml`) and Ollama.
3. Starts the selected backend and frontend.

Backend choices:

- `spring`  — Spring Boot (`finalAssignmentBackend`; external REST+WS 8080 / internal REST 9080 / DB `traffic`)
- `go`      — Go / Gin (`final_assignment_backend_go`; REST 8080 / DB `traffic`)
- `quarkus` — Quarkus (`final_assignment_backend_quarkus`; external REST+WS 8080 / internal REST 9080 / DB `traffic`)
- `cloud`   — Spring Cloud microservices (`finalAssignmentCloud`; gateway 8080)

`cloud` starts the full Spring Cloud chain, not just the gateway:

1. Packages `finalAssignmentCloud` (`mvn -DskipTests package`)
2. Starts user/auth/traffic/audit/system/search/rag, then the gateway on 8080
3. Uses `finalAssignmentCloud/config/local-dev.yml` so local startup does not need Nacos config or extra MySQL shards
4. Remaps user to `18082` and traffic to `18083` so they do not collide with Redpanda Pandaproxy (`8082`) and Debezium (`8083`)

Standalone (no frontend, leave the stack running):

```bat
powershell -ExecutionPolicy Bypass -File scripts\start-cloud-backend.ps1 -LogDir artifacts\startup\cloud-manual
```

Then run k6 against the gateway:

```powershell
powershell -ExecutionPolicy Bypass -File scripts\performance\run-load-tests.ps1 -Backend cloud -Duration 20s
```

Set `CLOUD_INCLUDE_AI=true` (or `scripts\start-cloud-backend.ps1 -IncludeAi`) to also start `finalassignmentcloud-ai` on 18086. The module is in the Maven reactor; the jar is large because of GraalPy. Chat defaults to local Ollama **llama3.2** (`OLLAMA_CHAT_MODEL`). Set `CLOUD_USE_NACOS=true` to register services with the Nacos container from `finalAssignmentCloud/compose.yaml`.

- `none`    — no backend

Frontend choices:

- `flutter` — Flutter web (`final_assignment_front`; http://127.0.0.1:3000)
- `react`   — React + Vite (`final_assignment_front_react`; http://127.0.0.1:5173)
- `none`    — no frontend

To skip the interactive menus, pass `-b <backend>` and/or `-f <frontend>`;
use `-e` to skip the local environment startup:

The backend uses the local MySQL database by default:

```text
jdbc:mysql://localhost:3306/traffic
```

Each startup run writes detailed logs to `artifacts/startup/<timestamp>/`, including:

- `startup.log` for the top-level startup summary and environment snapshot
- `environment.log`, `docker-compose.log`, and `docker-compose-ps.log` for Docker/Ollama startup
- `backend.log` and `backend.err.log` for Spring Boot
- `flutter-pub-get.log`, `flutter-pub-get.err.log`, `frontend.log`, and `frontend.err.log` for Flutter or React

When a step fails, the scripts print the log directory, recent log tails, port diagnostics, and Docker Compose service status before exiting.

Ctrl-C cleanup is handled by the main startup scripts. Pressing Ctrl-C stops the selected frontend and backend process trees, leftover `go-backend.exe` binaries under `artifacts/startup/`, and, by default, the project Docker Compose stack plus the Ollama process started by the script. Set `STOP_LOCAL_SERVICES_ON_EXIT=false` to leave dependencies running, or use `STOP_DOCKER_ON_EXIT=false` / `STOP_OLLAMA_ON_EXIT=false` to control them separately.

Before starting a backend or frontend, `start-dev.ps1` clears leftover **project-owned** processes still holding the usual ports (8080/9080, the Cloud service ports 8081/18082/18083/8084/18085/18086/18087/18088, and the React/Flutter web ports plus their fallback ports such as 15173), including a previous run's `artifacts/startup/*/go-backend` binary. Unrelated processes on those ports are left alone and still cause a startup error. Set `CLEAR_STALE_PROJECT_PROCESSES=false` to keep the old "fail if busy" behavior.

To stop leftovers without starting anything:

```bat
scripts\stop-all.bat
```

```sh
sh scripts/stop-all.sh
```

`stop-all` is equivalent to `scripts\start-all.bat --stop`. It stops leftover project processes and, unless disabled, the Docker Compose stack / Ollama used by this repo.

## Common Options

Start a specific backend/frontend without the interactive menu:

```bat
scripts\start-all.bat -b go -f flutter
```

Skip the backend or frontend:

```bat
scripts\start-all.bat -b none -f react      rem frontend only
scripts\start-all.bat -b quarkus -f none    rem backend only
```

Skip the local Docker/Ollama environment startup (like `START_LOCAL_SERVICES=false`):

```bat
scripts\start-all.bat -b spring -f flutter -e
```

The same flags work on Linux / macOS:

```sh
sh scripts/start-all.sh -b go -f flutter
sh scripts/start-all.sh -b none -f react
sh scripts/start-all.sh -b quarkus -f none -e
```

After the frontend is ready, the scripts open it in your default browser by
default. Set `OPEN_BROWSER=false` to skip this, or `BROWSER_URL` to point it
somewhere else (it defaults to the selected frontend's ready URL: Flutter
`http://127.0.0.1:3000`, React `http://127.0.0.1:5173`):

```bat
set OPEN_BROWSER=false
scripts\start-all.bat
```

```sh
OPEN_BROWSER=false sh scripts/start-all.sh
```

On Windows, before starting Flutter the `start-dev.ps1` path clears any stale
`flutter run -d web-server` process still holding the web port (3000), so a
leftover dev server from a previous session no longer causes the new Flutter
process to fail binding. Only processes whose command line matches a Flutter
web-server run are stopped; another service holding the port is reported and
left alone.

Skip Docker/Ollama and only start backend + frontend:

```bat
set START_LOCAL_SERVICES=false
scripts\start-all.bat
```

```sh
START_LOCAL_SERVICES=false sh scripts/start-all.sh
```

Skip only Ollama:

```bat
set START_OLLAMA=false
scripts\start-all.bat
```

```sh
START_OLLAMA=false sh scripts/start-all.sh
```

Use a Flutter installation outside `PATH`:

```bat
set FLUTTER_CMD=C:\Users\tutic\Flutter\flutter\bin\flutter.bat
scripts\start-all.bat
```

Use a different MySQL password:

```bat
set DB_PASSWORD=your_password
scripts\start-all.bat
```

Tune readiness checks when the first build or startup is slow:

```bat
set BACKEND_HEALTH_WAIT_SECONDS=180
set FRONTEND_WAIT_SECONDS=180
scripts\start-all.bat
```

`FLUTTER_WAIT_SECONDS` is still supported as the legacy default when
`FRONTEND_WAIT_SECONDS` is not set.

The Flutter web frontend runs in **release** mode by default
(`FLUTTER_WEB_RELEASE=true`). Flutter Web's debug (DDC) build loads thousands of
modules over DWDS WebSockets and renders a blank/black page in some browsers
(Firefox, and sometimes Chrome), whereas the release build is a single
precompiled `main.dart.js` that renders reliably. It keeps the `web-server`
device on the fixed `:3000` port (so backend CORS stays valid). Set
`FLUTTER_WEB_RELEASE=false` to switch back to the debug build when you need hot
reload:

```bat
set FLUTTER_WEB_RELEASE=false
scripts\start-all.bat
```

Note: the first release compile is slower than the incremental debug build, so
the Flutter readiness check automatically waits longer in release mode.


React is started with Vite pointed at the selected backend's external URL.
Spring Boot, Quarkus, Go, and Spring Cloud all default to `8080` for both REST
and WebSocket. Spring/Quarkus still serve internal REST on `9080`
(`BACKEND_INTERNAL_PORT`); frontends should talk to the external port, not
the internal one:

```bat
set REACT_API_BASE_URL=http://127.0.0.1:8080
set REACT_WS_BASE_URL=ws://127.0.0.1:8080
scripts\start-all.bat -b spring -f react
```

When React is selected, the startup script also defaults `FRONTEND_URL` to
`http://127.0.0.1:5173` so the backend accepts the Vite dev origin.

For the Go backend, `BACKEND_PORT` defaults to `8080`. If Windows reports that
`8080` is not bindable even though no process is listening on it, the startup
script automatically falls back to `18080`, `18081`, then `18082`, and updates
React and Flutter API/WebSocket URLs to the selected port.


When `START_LOCAL_SERVICES=false` / `-e`, the scripts default
`MANAGEMENT_HEALTH_REDIS_ENABLED=false` so Spring's `/actuator/health` can
come up without Redis. Quarkus is probed at `http://127.0.0.1:8080/readyz`
on the external NetWorkHandler port. After the backend is healthy, set
`SMOKE_LOGIN=true` to POST `/api/auth/login` (defaults `admin` / `admin123`)
and require a `jwtToken` or `accessToken` in the JSON body.

Flutter's web port defaults to `3000` and, like React, auto-falls back when
the port is reserved by Windows but has no listener (`13000`, `3001`,
`24678`). Set `FLUTTER_WEB_URL` or `--web-port` explicitly to disable that.

On Windows, Hyper-V/WSL excluded TCP ranges can make Vite's default `5173`
fail with `EACCES` even when nothing is listening. The startup script then
tries `15173`, `4173`, and `51730`, updates `REACT_DEV_URL` / `FRONTEND_URL` /
`BROWSER_URL`, and points the backend CORS origin at the selected port. Set
`REACT_DEV_URL` explicitly to disable the fallback, or change
`REACT_FALLBACK_PORTS`.
 Set `BACKEND_PORT` explicitly
to disable the fallback, or adjust `GO_BACKEND_FALLBACK_PORTS` to use a
different candidate list. The Go runner also defaults `GOCACHE` to
`artifacts/go-build-cache` and builds the backend into the current startup log
directory before running it, so local OS build-cache permissions or stale
`go run` binaries do not prevent startup.

Move startup logs to another directory:

```bat
set STARTUP_LOG_ROOT=C:\tmp\final-assignment-startup
scripts\start-all.bat
```

Enable sensitive data encryption and blind-index generation:

```bat
set SENSITIVE_DATA_ENCRYPTION_ENABLED=true
set SENSITIVE_DATA_ENCRYPTION_KEY=your_32_byte_base64_or_strong_secret
set SENSITIVE_DATA_BLIND_INDEX_KEY=another_32_byte_base64_or_strong_secret
scripts\start-all.bat
```

Use Ollama for RAG embeddings:

```bat
set RAG_EMBEDDING_ENABLED=true
set RAG_EMBEDDING_PROVIDER=ollama
set RAG_EMBEDDING_MODEL=nomic-embed-text
set RAG_EMBEDDING_DIMENSIONS=768
scripts\start-all.bat
```

The Ollama model must exist locally before the backend can turn `rag_chunk` rows into vectors:

```powershell
ollama pull nomic-embed-text
```

## Local Infrastructure

`scripts\dev-compose.yml` contains:

- Redis
- Redpanda
- Elasticsearch 9.4.1
- Debezium Connect

Redpanda exposes its Kafka API on host port `9092` by default. On Windows,
Hyper-V/WSL can reserve that range and make Docker fail with `ports are not
available`. The `start-all` / `start-env` scripts automatically fall back to
`19092` when `9092` is not bindable, and they pass the same port to backend
Kafka bootstrap variables. Set `REDPANDA_KAFKA_HOST_PORT=19092` explicitly when
running `docker compose` by hand, or change `REDPANDA_KAFKA_FALLBACK_PORTS` to
custom fallback candidates.

The default Elasticsearch image is Elastic GA 9.4.1. The backend still uses the Spring Boot managed `elasticsearch-java 9.2.2` client, which can connect to newer 9.x minor server versions; upgrade the client separately only when 9.4-specific typed APIs are needed. Override the image with `ELASTICSEARCH_IMAGE=docker.elastic.co/elasticsearch/elasticsearch:<version>` when testing another Elasticsearch server.

RAG vector documents are written to the Elasticsearch `rag_chunk_current` alias after `rag_embedding_task` rows are consumed. The local default uses Ollama `nomic-embed-text` with 768 dimensions; change `RAG_EMBEDDING_MODEL` and `RAG_EMBEDDING_DIMENSIONS` together when switching models.

Start only the infrastructure:

```powershell
docker compose -f scripts\dev-compose.yml up -d
```

`scripts\start-env.bat` auto-detects Docker Desktop (registry, well-known paths, or
the Docker CLI location) and launches it when the daemon is not ready. Set
`DOCKER_DESKTOP_PATH` to an absolute path to override, or to a non-existent path to
disable auto-launch. `START_DOCKER=false` and `START_OLLAMA=false` skip either part.

Reset only the local Redpanda data volume after an incompatible Redpanda image
upgrade, for example when the container fails with `Attempted to upgrade from
incompatible logical version ...`:

```powershell
powershell -ExecutionPolicy Bypass -File scripts\reset-redpanda-dev-data.ps1
```

For non-interactive recovery:

```powershell
powershell -ExecutionPolicy Bypass -File scripts\reset-redpanda-dev-data.ps1 -Force
```

This deletes only the local `final-assignment-dev_redpanda-data` Kafka log
volume and recreates Redpanda plus Debezium Connect. It does not delete MySQL,
Redis, or Elasticsearch data.

Start the Spring Boot backend only:

```bat
scripts\start-backend-dev.bat
```

## MySQL CDC Search Sync

The engineering-grade search path is:

```text
MySQL binlog -> Debezium Connect -> Redpanda -> Spring Boot CDC Consumer -> Elasticsearch
```

Start the required services and register the connector:

```powershell
docker compose -f scripts\dev-compose.yml up -d redpanda elasticsearch debezium-connect
$env:MYSQL_CDC_PASSWORD='your_cdc_password'
powershell -ExecutionPolicy Bypass -File scripts\debezium\register-mysql-cdc.ps1
```

Enable the backend consumer:

```bat
set CDC_ELASTICSEARCH_ENABLED=true
```

See the root `README.md` for MySQL binlog and CDC user setup.

## Smoke Tests

Run the local auth + AI stream chain test:

```powershell
powershell -ExecutionPolicy Bypass -File scripts\test-ai-chain.ps1
```

This checks:

- frontend entry page
- frontend AI stream modules
- backend auth flow
- CORS preflight
- Ollama availability
- `/api/ai/chat/stream` SSE output

Use strict provider mode when the backend must call a real AI provider instead of the mock provider:

```powershell
powershell -ExecutionPolicy Bypass -File scripts\test-ai-chain.ps1 -StrictProvider
```

## Load Tests

k6 and wrk load-test scripts live under `scripts\k6` and `scripts\wrk`.

Run the local all-round load-test orchestration:

```powershell
powershell -ExecutionPolicy Bypass -File scripts\performance\run-load-tests.ps1 `
  -Duration 20s `
  -DriverVus 8 `
  -AdminVus 6 `
  -SuperVus 2 `
  -LoginRate 0 `
  -IncludeModel
```

Cloud 网关压测：

```powershell
powershell -ExecutionPolicy Bypass -File scripts\start-cloud-backend.ps1 -IncludeAi
powershell -ExecutionPolicy Bypass -File scripts\performance\run-load-tests.ps1 `
  -Backend cloud -Duration 20s -DriverVus 8 -AdminVus 6 -SuperVus 2 -LoginRate 0
```

压测报告：

- 2026-09-21 四后端总览：`docs\performance\load-test-2026-09-21.md`
  - Spring：`docs\performance\load-test-2026-09-21-spring.md`
  - Cloud：`docs\performance\load-test-2026-09-21-cloud.md`
  - Quarkus：`docs\performance\load-test-2026-09-21-quarkus.md`
  - Go：`docs\performance\load-test-2026-09-21-go.md`
- Spring 单体（2026-06-01）：`docs\performance\load-test-2026-06-01.md`
- 更早记录：`docs\performance\load-test-2026-05-30.md`

原始输出写到 `artifacts\k6` 和 `artifacts\wrk`（Git 忽略）。

Run the Kafka/Redpanda Pandaproxy load-test orchestration:

```powershell
powershell -ExecutionPolicy Bypass -File scripts\performance\run-kafka-load-tests.ps1 `
  -Duration 20s `
  -K6Rate 20 `
  -K6Vus 16 `
  -WrkConnections 32 `
  -BatchSize 10
```

This scenario writes to the dedicated `perf-kafka-http` topic through Redpanda
Pandaproxy. k6 and wrk are HTTP load-test tools, so the scripts measure Kafka
produce through Redpanda's HTTP proxy rather than raw Kafka protocol throughput.

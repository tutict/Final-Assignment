$ErrorActionPreference = "Stop"

# Interactive startup for the Final Assignment project.
#
# One menu pick selects the backend implementation and the frontend app, then
# starts local dependencies (optional), the backend, and the frontend.
#
# Backends:
#   spring  - finalAssignmentBackend      (main; external REST+WS 8080, internal REST 9080)
#   go      - final_assignment_backend_go (Gin main app; REST 8080, DB traffic)
#   quarkus - final_assignment_backend_quarkus (Gradle/Quarkus; external REST+WS 8080, internal REST 9080)
#   cloud   - finalAssignmentCloud        (Spring Cloud microservices; gateway 8080)
#   none    - skip the backend
#
# Frontends:
#   flutter - final_assignment_front       (web-server, http://127.0.0.1:3000)
#   react   - final_assignment_front_react (Vite,   http://127.0.0.1:5173)
#   none    - skip the frontend
#
# Flags:  -b spring|go|quarkus|cloud|none   skip the menu for the backend
#         -f flutter|react|none             skip the menu for the frontend
#         -e|--no-env                       skip local Docker/Ollama startup
#         -h|--help                         show this usage

function Show-Usage {
    @"
Usage: scripts\start-dev.bat [-b backend] [-f frontend] [-e] [-s] [-h]

Starts:
  1. Local Docker/Ollama environment (unless START_LOCAL_SERVICES=false or -e)
  2. The selected backend implementation
  3. The selected frontend app

Backend choices: spring | go | quarkus | cloud | none
Frontend choices: flutter | react | none

Optional flags / environment variables:
  -b, --backend <name>         Backend implementation to start (skips the menu).
  -f, --frontend <name>        Frontend app to start (skips the menu).
  -e, --no-env                 Skip local Docker/Ollama environment startup.
  -s, --stop                   Stop leftover project processes from previous runs, then exit.
  -h, --help                   Show this usage.

  START_LOCAL_SERVICES         Start Docker services and Ollama before backend. Default: true
  STOP_LOCAL_SERVICES_ON_EXIT  Stop Docker/Ollama on Ctrl-C or script exit. Default: START_LOCAL_SERVICES
  STOP_DOCKER_ON_EXIT          Stop Docker Compose services on exit. Default: STOP_LOCAL_SERVICES_ON_EXIT
  STOP_OLLAMA_ON_EXIT          Stop Ollama started by this script on exit. Default: STOP_LOCAL_SERVICES_ON_EXIT
  STARTUP_LOG_ROOT             Root log directory. Default: artifacts\startup
  BACKEND_PROFILE              Spring profile. Default: dev
  BACKEND_ARGS                 Extra Maven/Spring Boot plugin arguments.
  BACKEND_PORT                 External backend port. Default: 8080; Go auto-falls back when unavailable unless explicitly set
  GO_BACKEND_FALLBACK_PORTS    Comma-separated Go backend fallback ports. Default: 18080,18081,18082
  BACKEND_INTERNAL_PORT        Internal REST port for Spring/Quarkus. Default: 9080
  BACKEND_WAIT_SECONDS         Initial delay before health polling. Default: 8
  BACKEND_HEALTH_WAIT_SECONDS  Backend health timeout. Default: 120
  BACKEND_HEALTH_URL           Health URL. Default: http://127.0.0.1:8080/actuator/health
  DB_URL, DB_USERNAME, DB_PASSWORD  Short aliases used when SPRING_DATASOURCE_* is unset.
  REDPANDA_KAFKA_HOST_PORT     Redpanda Kafka host port. Default: 9092, auto-falls back when unavailable
  REDPANDA_KAFKA_FALLBACK_PORTS Comma-separated fallback Kafka host ports. Default: 19092,19093,19094
  APP_ENV                      Flutter APP_ENV dart define. Default: dev
  API_BASE_URL                 Flutter API base URL. Default: selected backend external URL
  WS_BASE_URL                  Flutter WebSocket URL. Default: selected backend external URL
  MVN_CMD                      Maven executable path.
  GRADLE_CMD                   Gradle executable path.
  GO_CMD                       Go executable path.
  GOCACHE                      Go build cache path. Default: artifacts\go-build-cache
  FLUTTER_CMD                  Flutter executable path.
  FLUTTER_DEVICE               Flutter device id. Default: web-server
  FLUTTER_ARGS                 Extra flutter run arguments. Default: --web-hostname 127.0.0.1 --web-port 3000
  FRONTEND_WAIT_SECONDS        Frontend readiness timeout. Default: FLUTTER_WAIT_SECONDS or 120
  FLUTTER_WAIT_SECONDS         Legacy frontend readiness timeout. Default: 120
  FLUTTER_WEB_URL              Flutter web readiness URL. Default: http://127.0.0.1:3000
  REACT_DEV_URL                React dev server readiness URL. Default: http://127.0.0.1:5173; auto-falls back when unavailable unless explicitly set
  REACT_FALLBACK_PORTS         Comma-separated React dev-server fallback ports. Default: 15173,4173,51730
  REACT_API_BASE_URL           React API base URL. Default: selected backend external URL
  REACT_WS_BASE_URL            React WebSocket base URL. Default: selected backend external URL
  REACT_ARGS                   Extra npm run dev arguments.
  FLUTTER_FALLBACK_PORTS       Comma-separated Flutter web fallback ports. Default: 13000,3001,24678
  SMOKE_LOGIN                  POST /api/auth/login after the backend is healthy. Default: false
  SMOKE_LOGIN_USERNAME         Login smoke username. Default: admin
  SMOKE_LOGIN_PASSWORD         Login smoke password. Default: admin123
  OPEN_BROWSER                 Open the frontend in a browser after it is ready. Default: true
  BROWSER_URL                  URL to open when OPEN_BROWSER=true. Default: the selected frontend's ready URL
  BROWSER_OVERRIDE             Force a specific browser (chrome, edge, firefox, default). Default: auto (Firefox -> Chrome)
  NPM_CMD                      npm executable path.
  CLEAR_STALE_FLUTTER_PORT     Clear a stale Flutter web-server holding the web port before startup. Default: true
  CLEAR_STALE_PROJECT_PROCESSES Clear leftover project backends/frontends holding startup ports. Default: true
"@ | Write-Host
}

# ---- arg parsing -----------------------------------------------------------
$menuBackend = $null
$menuFrontend = $null
$skipEnv = $false
$stopOnly = $false
for ($i = 0; $i -lt $args.Count; $i++) {
    switch -Regex ($args[$i]) {
        "^-h$|^--help$" { Show-Usage; exit 0 }
        "^-b$|^--backend$" { $menuBackend = $args[++$i]; continue }
        "^-f$|^--frontend$" { $menuFrontend = $args[++$i]; continue }
        "^-e$|^--no-env$" { $skipEnv = $true; continue }
        "^-s$|^--stop$" { $stopOnly = $true; continue }
        default {
            Write-Host "[ERROR] Unknown argument: $($args[$i])"
            Show-Usage
            exit 1
        }
    }
}

$script:BackendProcess = $null
$script:FrontendProcess = $null
$script:CleanupStarted = $false
$script:FailureContextShown = $false
$script:ExitCode = 0

$ScriptDir = Split-Path -Parent $MyInvocation.MyCommand.Path
$RootDir = (Resolve-Path (Join-Path $ScriptDir "..")).Path
$SpringDir = Join-Path $RootDir "finalAssignmentBackend"
$GoDir = Join-Path $RootDir "final_assignment_backend_go"
$QuarkusDir = Join-Path $RootDir "final_assignment_backend_quarkus"
$CloudDir = Join-Path $RootDir "finalAssignmentCloud"
$FlutterDir = Join-Path $RootDir "final_assignment_front"
$ReactDir = Join-Path $RootDir "final_assignment_front_react"
$ComposeFile = Join-Path $ScriptDir "dev-compose.yml"

function Get-EnvValue([string]$Name, [string]$Default = "") {
    $value = [Environment]::GetEnvironmentVariable($Name, "Process")
    if ([string]::IsNullOrWhiteSpace($value)) { return $Default }
    return $value
}

function Set-DefaultEnv([string]$Name, [string]$Default) {
    $value = [Environment]::GetEnvironmentVariable($Name, "Process")
    if ([string]::IsNullOrWhiteSpace($value)) {
        [Environment]::SetEnvironmentVariable($Name, $Default, "Process")
        return $Default
    }
    return $value
}

$StartLocalServices = Set-DefaultEnv "START_LOCAL_SERVICES" "true"
if ($skipEnv) { $StartLocalServices = "false" }
$BackendProfile = Set-DefaultEnv "BACKEND_PROFILE" "dev"
Set-DefaultEnv "JWT_SECRET" "dev-jwt-secret-key-for-local-startup-please-change-1234567890" | Out-Null
Set-DefaultEnv "INTERNAL_SERVICE_TOKEN" "dev-internal-service-token-32bytes-ok" | Out-Null
Set-DefaultEnv "APP_DEV_SERVICES_ENABLED" "false" | Out-Null
Set-DefaultEnv "APP_DOCKER_STARTUP_SCRIPT_ENABLED" "false" | Out-Null
Set-DefaultEnv "APP_OLLAMA_STARTUP_SCRIPT_ENABLED" "false" | Out-Null
Set-DefaultEnv "APP_DEV_SERVICES_REDPANDA_ENABLED" "false" | Out-Null
Set-DefaultEnv "APP_ELASTICSEARCH_FALLBACK_ENABLED" "true" | Out-Null
Set-DefaultEnv "APP_ELASTICSEARCH_SYNC_ENABLED" "false" | Out-Null
Set-DefaultEnv "SPRING_DATA_ELASTICSEARCH_SKIP_REPOSITORY_INIT" "true" | Out-Null
Set-DefaultEnv "SPRING_DEVTOOLS_RESTART_ENABLED" "false" | Out-Null
Set-DefaultEnv "SPRING_KAFKA_LISTENER_AUTO_STARTUP" "false" | Out-Null
Set-DefaultEnv "MANAGEMENT_HEALTH_ELASTICSEARCH_ENABLED" "false" | Out-Null
if ($StartLocalServices -ine "true") {
    Set-DefaultEnv "MANAGEMENT_HEALTH_REDIS_ENABLED" "false" | Out-Null
}
Set-DefaultEnv "SPRING_AI_OLLAMA_INIT_PULL_MODEL_STRATEGY" "never" | Out-Null

if ([string]::IsNullOrWhiteSpace($env:SPRING_DATASOURCE_URL) -and -not [string]::IsNullOrWhiteSpace($env:DB_URL)) { $env:SPRING_DATASOURCE_URL = $env:DB_URL }
if ([string]::IsNullOrWhiteSpace($env:SPRING_DATASOURCE_USERNAME) -and -not [string]::IsNullOrWhiteSpace($env:DB_USERNAME)) { $env:SPRING_DATASOURCE_USERNAME = $env:DB_USERNAME }
if ([string]::IsNullOrWhiteSpace($env:SPRING_DATASOURCE_PASSWORD) -and -not [string]::IsNullOrWhiteSpace($env:DB_PASSWORD)) { $env:SPRING_DATASOURCE_PASSWORD = $env:DB_PASSWORD }
Set-DefaultEnv "SPRING_DATASOURCE_URL" "jdbc:mysql://localhost:3306/traffic" | Out-Null
Set-DefaultEnv "SPRING_DATASOURCE_USERNAME" "root" | Out-Null
& (Join-Path $ScriptDir 'use-local-mysql.ps1')
Set-DefaultEnv "SPRING_DATASOURCE_DRIVER_CLASS_NAME" "com.mysql.cj.jdbc.Driver" | Out-Null
Set-DefaultEnv "SPRING_DATA_REDIS_HOST" "localhost" | Out-Null
Set-DefaultEnv "SPRING_DATA_REDIS_PORT" "6379" | Out-Null
$SpringKafkaBootstrapExplicit = -not [string]::IsNullOrWhiteSpace((Get-EnvValue "SPRING_KAFKA_BOOTSTRAP_SERVERS"))
$KafkaBootstrapExplicit = -not [string]::IsNullOrWhiteSpace((Get-EnvValue "KAFKA_BOOTSTRAP_SERVERS"))
$QuarkusKafkaBootstrapExplicit = -not [string]::IsNullOrWhiteSpace((Get-EnvValue "QUARKUS_KAFKA_BOOTSTRAP_SERVERS"))
$RedpandaKafkaHostPortExplicit = -not [string]::IsNullOrWhiteSpace((Get-EnvValue "REDPANDA_KAFKA_HOST_PORT"))
$RedpandaKafkaHostPort = Set-DefaultEnv "REDPANDA_KAFKA_HOST_PORT" "9092"
$RedpandaKafkaFallbackPorts = Set-DefaultEnv "REDPANDA_KAFKA_FALLBACK_PORTS" "19092,19093,19094"
Set-DefaultEnv "SPRING_KAFKA_BOOTSTRAP_SERVERS" "localhost:$RedpandaKafkaHostPort" | Out-Null
Set-DefaultEnv "KAFKA_BOOTSTRAP_SERVERS" "localhost:$RedpandaKafkaHostPort" | Out-Null
Set-DefaultEnv "QUARKUS_KAFKA_BOOTSTRAP_SERVERS" "localhost:$RedpandaKafkaHostPort" | Out-Null

$AppEnv = Set-DefaultEnv "APP_ENV" "dev"
$ApiBaseUrlExplicit = -not [string]::IsNullOrWhiteSpace((Get-EnvValue "API_BASE_URL"))
$WsBaseUrlExplicit = -not [string]::IsNullOrWhiteSpace((Get-EnvValue "WS_BASE_URL"))
$ApiBaseUrl = Set-DefaultEnv "API_BASE_URL" "http://localhost:8080"
$WsBaseUrl = Set-DefaultEnv "WS_BASE_URL" "ws://localhost:8080"
$BackendPortExplicit = -not [string]::IsNullOrWhiteSpace((Get-EnvValue "BACKEND_PORT"))
$BackendPort = Set-DefaultEnv "BACKEND_PORT" "8080"
$BackendInternalPort = Set-DefaultEnv "BACKEND_INTERNAL_PORT" "9080"
$GoBackendFallbackPorts = Set-DefaultEnv "GO_BACKEND_FALLBACK_PORTS" "18080,18081,18082"
$BackendWaitSeconds = [int](Set-DefaultEnv "BACKEND_WAIT_SECONDS" "8")
$BackendHealthWaitSeconds = [int](Set-DefaultEnv "BACKEND_HEALTH_WAIT_SECONDS" "120")
$BackendHealthUrlExplicit = -not [string]::IsNullOrWhiteSpace((Get-EnvValue "BACKEND_HEALTH_URL"))
$BackendHealthUrl = Set-DefaultEnv "BACKEND_HEALTH_URL" "http://127.0.0.1:$BackendPort/actuator/health"
$FlutterDevice = Set-DefaultEnv "FLUTTER_DEVICE" "web-server"
$FlutterArgs = Set-DefaultEnv "FLUTTER_ARGS" "--web-hostname 127.0.0.1 --web-port 3000"
$ReactDevUrlExplicit = -not [string]::IsNullOrWhiteSpace((Get-EnvValue "REACT_DEV_URL"))
# Flutter Web's debug (DDC) build loads thousands of modules over DWDS WebSockets
# and renders a blank page in some browsers (Firefox; sometimes Chrome). The
# release build is a single precompiled main.dart.js and renders reliably. Default
# to release; set FLUTTER_WEB_RELEASE=false to go back to the debug build.
$FlutterWebRelease = Set-DefaultEnv "FLUTTER_WEB_RELEASE" "true"
$ReactDevUrl = Set-DefaultEnv "REACT_DEV_URL" "http://127.0.0.1:5173"
$ReactFallbackPorts = Set-DefaultEnv "REACT_FALLBACK_PORTS" "15173,4173,51730"
$FrontendUrlExplicit = -not [string]::IsNullOrWhiteSpace((Get-EnvValue "FRONTEND_URL"))
$FlutterUrlExplicit = -not [string]::IsNullOrWhiteSpace((Get-EnvValue "FLUTTER_URL"))
$ReactApiBaseUrlExplicit = -not [string]::IsNullOrWhiteSpace((Get-EnvValue "REACT_API_BASE_URL")) -or -not [string]::IsNullOrWhiteSpace((Get-EnvValue "VITE_API_BASE_URL"))
$ReactWsBaseUrlExplicit = -not [string]::IsNullOrWhiteSpace((Get-EnvValue "REACT_WS_BASE_URL")) -or -not [string]::IsNullOrWhiteSpace((Get-EnvValue "VITE_WS_BASE_URL"))
$ReactApiBaseUrl = Get-EnvValue "REACT_API_BASE_URL" (Get-EnvValue "VITE_API_BASE_URL")
$ReactWsBaseUrl = Get-EnvValue "REACT_WS_BASE_URL" (Get-EnvValue "VITE_WS_BASE_URL")
$ReactArgs = Set-DefaultEnv "REACT_ARGS" ""
$FlutterWaitSeconds = [int](Set-DefaultEnv "FLUTTER_WAIT_SECONDS" "120")
$FrontendWaitSeconds = [int](Set-DefaultEnv "FRONTEND_WAIT_SECONDS" ([string]$FlutterWaitSeconds))
$FlutterWebUrlExplicit = -not [string]::IsNullOrWhiteSpace((Get-EnvValue "FLUTTER_WEB_URL"))
$FlutterWebUrl = Set-DefaultEnv "FLUTTER_WEB_URL" "http://127.0.0.1:3000"
$FlutterFallbackPorts = Set-DefaultEnv "FLUTTER_FALLBACK_PORTS" "13000,3001,24678"
$SmokeLogin = Set-DefaultEnv "SMOKE_LOGIN" "false"
$SmokeLoginUsername = Set-DefaultEnv "SMOKE_LOGIN_USERNAME" "admin"
$SmokeLoginPassword = Set-DefaultEnv "SMOKE_LOGIN_PASSWORD" "admin123"
$ClearStaleFlutterPort = Set-DefaultEnv "CLEAR_STALE_FLUTTER_PORT" "true"
$ClearStaleProjectProcesses = Set-DefaultEnv "CLEAR_STALE_PROJECT_PROCESSES" "true"
$OpenBrowser = Set-DefaultEnv "OPEN_BROWSER" "true"
$BrowserUrlExplicit = -not [string]::IsNullOrWhiteSpace((Get-EnvValue "BROWSER_URL"))
$BrowserUrl = Get-EnvValue "BROWSER_URL"
$BrowserOverride = Set-DefaultEnv "BROWSER_OVERRIDE" "auto"
$StopLocalServicesOnExit = Set-DefaultEnv "STOP_LOCAL_SERVICES_ON_EXIT" $StartLocalServices
$StopDockerOnExit = Set-DefaultEnv "STOP_DOCKER_ON_EXIT" $StopLocalServicesOnExit
$StopOllamaOnExit = Set-DefaultEnv "STOP_OLLAMA_ON_EXIT" $StopLocalServicesOnExit

$StartupLogRoot = Set-DefaultEnv "STARTUP_LOG_ROOT" (Join-Path $RootDir "artifacts\startup")
$StartupRunId = Set-DefaultEnv "STARTUP_RUN_ID" (Get-Date -Format "yyyyMMdd-HHmmss")
$StartupLogDir = Set-DefaultEnv "STARTUP_LOG_DIR" (Join-Path $StartupLogRoot $StartupRunId)
New-Item -ItemType Directory -Force -Path $StartupLogDir | Out-Null
$GoBuildCache = Set-DefaultEnv "GOCACHE" (Join-Path $RootDir "artifacts\go-build-cache")
New-Item -ItemType Directory -Force -Path $GoBuildCache | Out-Null
$GoBackendBinary = Join-Path $StartupLogDir "go-backend.exe"

$StartupLog = Join-Path $StartupLogDir "startup.log"
$BackendLog = Join-Path $StartupLogDir "backend.log"
$BackendErrLog = Join-Path $StartupLogDir "backend.err.log"
$BackendRunner = Join-Path $StartupLogDir "run-backend.bat"
$FlutterPubLog = Join-Path $StartupLogDir "flutter-pub-get.log"
$FlutterPubErrLog = Join-Path $StartupLogDir "flutter-pub-get.err.log"
$FrontendLog = Join-Path $StartupLogDir "frontend.log"
$FrontendErrLog = Join-Path $StartupLogDir "frontend.err.log"
$FrontendRunner = Join-Path $StartupLogDir "run-frontend.bat"
$FlutterPubRunner = Join-Path $StartupLogDir "run-flutter-pub-get.bat"
$EnvStopLog = Join-Path $StartupLogDir "environment-stop.log"
$OllamaPidFile = Join-Path $StartupLogDir "ollama.pid"

function Write-Log([string]$Message) {
    Write-Host $Message
    Add-Content -LiteralPath $StartupLog -Encoding ASCII -Value "[$StartupRunId $(Get-Date -Format HH:mm:ss.fff)] $Message"
}

function Get-NetstatListenRows([int]$Port) {
    $netstat = Get-Command netstat.exe -ErrorAction SilentlyContinue
    if (-not $netstat) { return @() }

    $rows = @()
    try {
        foreach ($line in @(& $netstat.Source -ano -p tcp 2>$null)) {
            $parts = @($line -split '\s+' | Where-Object { -not [string]::IsNullOrWhiteSpace($_) })
            if ($parts.Count -lt 5 -or $parts[0] -ne "TCP" -or $parts[3] -ne "LISTENING") { continue }
            if ($parts[1] -notmatch ":$Port`$") { continue }
            $localAddress = $parts[1] -replace ":$Port`$", ""
            $rows += [pscustomobject]@{
                LocalAddress = $localAddress
                LocalPort = $Port
                ProcessId = [int]$parts[4]
            }
        }
    } catch {
        return @()
    }
    return $rows
}

function Test-PortListening([int]$Port) {
    try {
        if (@(Get-NetTCPConnection -LocalPort $Port -State Listen -ErrorAction SilentlyContinue).Count -gt 0) { return $true }
    } catch {}
    return @(Get-NetstatListenRows -Port $Port).Count -gt 0
}

function Test-TcpPortBindable([int]$Port) {
    if (Test-PortListening -Port $Port) { return $false }

    foreach ($address in @([System.Net.IPAddress]::Any, [System.Net.IPAddress]::Loopback)) {
        $listener = $null
        try {
            $listener = [System.Net.Sockets.TcpListener]::new($address, $Port)
            $listener.Server.ExclusiveAddressUse = $true
            $listener.Start()
        } catch {
            return $false
        } finally {
            if ($listener) { $listener.Stop() }
        }
    }
    return $true
}

function Test-RedpandaContainerRunning {
    $docker = Get-Command docker -ErrorAction SilentlyContinue
    if (-not $docker) { return $false }
    $previousPreference = $ErrorActionPreference
    try {
        $ErrorActionPreference = "Continue"
        $running = & $docker.Source inspect -f "{{.State.Running}}" final-assignment-redpanda 2>$null
        return @($running) -contains "true"
    } catch {
        return $false
    } finally {
        $ErrorActionPreference = $previousPreference
    }
}

function Get-RedpandaKafkaPublishedPort {
    $docker = Get-Command docker -ErrorAction SilentlyContinue
    if (-not $docker) { return $null }
    $previousPreference = $ErrorActionPreference
    try {
        $ErrorActionPreference = "Continue"
        $published = & $docker.Source port final-assignment-redpanda 9092/tcp 2>$null
        foreach ($line in @($published)) {
            if ($line -match ':(\d+)$') { return $Matches[1] }
        }
    } catch {
        return $null
    } finally {
        $ErrorActionPreference = $previousPreference
    }
    return $null
}

function Set-KafkaBootstrapDefaultsForRedpandaPort([string]$Port) {
    if (-not $SpringKafkaBootstrapExplicit) { [Environment]::SetEnvironmentVariable("SPRING_KAFKA_BOOTSTRAP_SERVERS", "localhost:$Port", "Process") }
    if (-not $KafkaBootstrapExplicit) { [Environment]::SetEnvironmentVariable("KAFKA_BOOTSTRAP_SERVERS", "localhost:$Port", "Process") }
    if (-not $QuarkusKafkaBootstrapExplicit) { [Environment]::SetEnvironmentVariable("QUARKUS_KAFKA_BOOTSTRAP_SERVERS", "localhost:$Port", "Process") }
}

function Use-RedpandaKafkaHostPort([string]$Port) {
    $script:RedpandaKafkaHostPort = [string]$Port
    [Environment]::SetEnvironmentVariable("REDPANDA_KAFKA_HOST_PORT", $script:RedpandaKafkaHostPort, "Process")
    Set-KafkaBootstrapDefaultsForRedpandaPort $script:RedpandaKafkaHostPort
}

function Use-BackendPort([string]$Port) {
    $script:BackendPort = [string]$Port
    [Environment]::SetEnvironmentVariable("BACKEND_PORT", $script:BackendPort, "Process")
    if (-not $BackendHealthUrlExplicit) {
        $script:BackendHealthUrl = "http://127.0.0.1:$script:BackendPort/actuator/health"
        [Environment]::SetEnvironmentVariable("BACKEND_HEALTH_URL", $script:BackendHealthUrl, "Process")
    }
}

function Resolve-RedpandaKafkaHostPort {
    if ($StartLocalServices -ine "true" -or ($BackendChoice -eq "none" -and $FrontendChoice -eq "none")) { return $null }
    if ($RedpandaKafkaHostPortExplicit) {
        Set-KafkaBootstrapDefaultsForRedpandaPort $RedpandaKafkaHostPort
        return $null
    }
    if (Test-RedpandaContainerRunning) {
        $publishedPort = Get-RedpandaKafkaPublishedPort
        if (-not [string]::IsNullOrWhiteSpace($publishedPort)) {
            $configuredPort = $script:RedpandaKafkaHostPort
            Use-RedpandaKafkaHostPort $publishedPort
            if ($publishedPort -ne $configuredPort) {
                return "Using existing Redpanda Kafka host port $publishedPort from the running final-assignment-redpanda container."
            }
        } else {
            Set-KafkaBootstrapDefaultsForRedpandaPort $RedpandaKafkaHostPort
        }
        return $null
    }

    $initialPort = [int]$script:RedpandaKafkaHostPort
    if (Test-TcpPortBindable $initialPort) {
        Use-RedpandaKafkaHostPort $script:RedpandaKafkaHostPort
        return $null
    }

    $fallbackCandidates = $RedpandaKafkaFallbackPorts -split '[,;\s]+' | Where-Object { -not [string]::IsNullOrWhiteSpace($_) }
    foreach ($candidateValue in $fallbackCandidates) {
        $candidate = 0
        if (-not [int]::TryParse($candidateValue, [ref]$candidate)) { continue }
        if (Test-TcpPortBindable $candidate) {
            Use-RedpandaKafkaHostPort ([string]$candidate)
            return "Redpanda Kafka host port $initialPort is not available; using $script:RedpandaKafkaHostPort instead."
        }
    }

    Fail "Redpanda Kafka host port $initialPort is not available, and no fallback ports are bindable. Set REDPANDA_KAFKA_HOST_PORT to a free port."
}

function Resolve-GoBackendPort {
    if ($BackendChoice -ne "go") { return $null }
    if ($BackendPortExplicit) { return $null }

    $initialPort = [int]$script:BackendPort
    if (Test-TcpPortBindable $initialPort) {
        Use-BackendPort $script:BackendPort
        return $null
    }

    $listeners = @(Get-PortListenerSummaries -Port $initialPort)
    if ($listeners.Count -gt 0) { return $null }

    $fallbackCandidates = $GoBackendFallbackPorts -split '[,;\s]+' | Where-Object { -not [string]::IsNullOrWhiteSpace($_) }
    foreach ($candidateValue in $fallbackCandidates) {
        $candidate = 0
        if (-not [int]::TryParse($candidateValue, [ref]$candidate)) { continue }
        if (Test-TcpPortBindable $candidate) {
            Use-BackendPort ([string]$candidate)
            return "Go backend port $initialPort is not bindable and has no listening process; using $script:BackendPort instead."
        }
    }

    return $null
}

function Get-ReactDevUrlParts {
    param([string]$Url)
    try {
        $uri = [Uri]$Url
        $hostName = if ([string]::IsNullOrWhiteSpace($uri.Host)) { "127.0.0.1" } else { $uri.Host }
        $port = if ($uri.IsDefaultPort -or $uri.Port -le 0) { 5173 } else { $uri.Port }
        return [pscustomobject]@{ Host = $hostName; Port = $port }
    } catch {
        return [pscustomobject]@{ Host = "127.0.0.1"; Port = 5173 }
    }
}

function Use-ReactDevPort([int]$Port) {
    $parts = Get-ReactDevUrlParts $script:ReactDevUrl
    $script:ReactDevUrl = "http://{0}:{1}" -f $parts.Host, $Port
    [Environment]::SetEnvironmentVariable("REACT_DEV_URL", $script:ReactDevUrl, "Process")
}

function Resolve-ReactDevPort {
    if ($FrontendChoice -ne "react") { return $null }
    if ($ReactDevUrlExplicit) { return $null }

    $parts = Get-ReactDevUrlParts $script:ReactDevUrl
    $initialPort = [int]$parts.Port
    if (Test-TcpPortBindable $initialPort) { return $null }

    $listeners = @(Get-PortListenerSummaries -Port $initialPort)
    if ($listeners.Count -gt 0) { return $null }

    $fallbackCandidates = $ReactFallbackPorts -split '[,;\s]+' | Where-Object { -not [string]::IsNullOrWhiteSpace($_) }
    foreach ($candidateValue in $fallbackCandidates) {
        $candidate = 0
        if (-not [int]::TryParse($candidateValue, [ref]$candidate)) { continue }
        if (Test-TcpPortBindable $candidate) {
            Use-ReactDevPort $candidate
            return "React dev port $initialPort is not bindable and has no listening process; using $($parts.Host):$candidate instead."
        }
    }

    Fail "React dev port $initialPort is not available, and no fallback ports are bindable. Set REACT_DEV_URL to a free port, or adjust REACT_FALLBACK_PORTS."
}


function Get-FlutterWebUrlParts {
    param([string]$Url)
    try {
        $uri = [Uri]$Url
        $hostName = if ([string]::IsNullOrWhiteSpace($uri.Host)) { "127.0.0.1" } else { $uri.Host }
        $port = if ($uri.IsDefaultPort -or $uri.Port -le 0) { 3000 } else { $uri.Port }
        return [pscustomobject]@{ Host = $hostName; Port = $port }
    } catch {
        return [pscustomobject]@{ Host = "127.0.0.1"; Port = 3000 }
    }
}

function Use-FlutterWebPort([int]$Port) {
    $parts = Get-FlutterWebUrlParts $script:FlutterWebUrl
    $script:FlutterWebUrl = "http://{0}:{1}" -f $parts.Host, $Port
    [Environment]::SetEnvironmentVariable("FLUTTER_WEB_URL", $script:FlutterWebUrl, "Process")
    if ($script:FlutterArgs -match "--web-port\s+\d+") {
        $script:FlutterArgs = [regex]::Replace($script:FlutterArgs, "--web-port\s+\d+", "--web-port $Port")
    } else {
        $script:FlutterArgs = "$($script:FlutterArgs) --web-port $Port".Trim()
    }
    [Environment]::SetEnvironmentVariable("FLUTTER_ARGS", $script:FlutterArgs, "Process")
}

function Resolve-FlutterWebPort {
    if ($FrontendChoice -ne "flutter") { return $null }
    if ($FlutterWebUrlExplicit) { return $null }

    $parts = Get-FlutterWebUrlParts $script:FlutterWebUrl
    $initialPort = [int]$parts.Port
    if ($script:FlutterArgs -match "--web-port\s+(\d+)") { $initialPort = [int]$Matches[1] }
    if (Test-TcpPortBindable $initialPort) {
        Use-FlutterWebPort $initialPort
        return $null
    }

    $listeners = @(Get-PortListenerSummaries -Port $initialPort)
    if ($listeners.Count -gt 0) { return $null }

    $fallbackCandidates = $FlutterFallbackPorts -split '[,;\s]+' | Where-Object { -not [string]::IsNullOrWhiteSpace($_) }
    foreach ($candidateValue in $fallbackCandidates) {
        $candidate = 0
        if (-not [int]::TryParse($candidateValue, [ref]$candidate)) { continue }
        if (Test-TcpPortBindable $candidate) {
            Use-FlutterWebPort $candidate
            return "Flutter web port $initialPort is not bindable and has no listening process; using $($parts.Host):$candidate instead."
        }
    }

    Fail "Flutter web port $initialPort is not available, and no fallback ports are bindable. Set FLUTTER_WEB_URL/FLUTTER_ARGS or FLUTTER_FALLBACK_PORTS."
}

function Assert-BatSafeArgs([string]$Value, [string]$Name) {
    if ([string]::IsNullOrWhiteSpace($Value)) { return }
    if ($Value -match '[&|<>^%]') {
        Fail "$Name contains unsafe cmd.exe characters. Remove & | < > ^ % from the value."
    }
}

# ---- interactive menu ------------------------------------------------------
function Select-Option {
    param([Parameter(Mandatory = $true)][string]$Prompt, [Parameter(Mandatory = $true)][object[]]$Options)
    for ($idx = 0; $idx -lt $Options.Count; $idx++) {
        Write-Host ("  [{0}] {1}" -f $idx, $Options[$idx].Label)
    }
    while ($true) {
        $choice = Read-Host $Prompt
        if ($choice -match '^\d+$' -and [int]$choice -lt $Options.Count) {
            return $Options[[int]$choice].Value
        }
        Write-Host "  Invalid choice. Enter 0-$($Options.Count - 1)."
    }
}

$BackendChoices = @(
    @{ Label = "Spring Boot (main, finalAssignmentBackend) - REST+WS 8080 / internal 9080"; Value = "spring" }
    @{ Label = "Go / Gin (final_assignment_backend_go) - REST 8080 / DB traffic"; Value = "go" }
    @{ Label = "Quarkus (final_assignment_backend_quarkus) - REST+WS 8080 / internal 9080"; Value = "quarkus" }
    @{ Label = "Spring Cloud microservices (finalAssignmentCloud) - gateway 8080"; Value = "cloud" }
    @{ Label = "None (backend only if frontend selected)"; Value = "none" }
)
$FrontendChoices = @(
    @{ Label = "Flutter Web (final_assignment_front) - http://127.0.0.1:3000"; Value = "flutter" }
    @{ Label = "React + Vite (final_assignment_front_react) - http://127.0.0.1:5173"; Value = "react" }
    @{ Label = "None (frontend only if backend selected)"; Value = "none" }
)

# Validate any flag-provided values first (fail fast, before prompting).
if (-not [string]::IsNullOrWhiteSpace($menuBackend)) {
    $BackendChoice = $menuBackend.ToLowerInvariant()
    if ($BackendChoice -notin @("spring", "go", "quarkus", "cloud", "none")) {
        Write-Host "[ERROR] Unknown backend: $menuBackend"
        Show-Usage
        exit 1
    }
}
if (-not [string]::IsNullOrWhiteSpace($menuFrontend)) {
    $FrontendChoice = $menuFrontend.ToLowerInvariant()
    if ($FrontendChoice -notin @("flutter", "react", "none")) {
        Write-Host "[ERROR] Unknown frontend: $menuFrontend"
        Show-Usage
        exit 1
    }
}

if ($stopOnly) {
    $BackendChoice = "none"
    $FrontendChoice = "none"
} else {
    # Prompt only for whatever was not provided via flags.
    if ([string]::IsNullOrWhiteSpace($menuBackend)) {
        Write-Host ""
        Write-Host "Choose the backend to start:"
        $BackendChoice = Select-Option -Prompt "Backend (0-$($BackendChoices.Count - 1))" -Options $BackendChoices
    }
    if ([string]::IsNullOrWhiteSpace($menuFrontend)) {
        Write-Host ""
        Write-Host "Choose the frontend to start:"
        $FrontendChoice = Select-Option -Prompt "Frontend (0-$($FrontendChoices.Count - 1))" -Options $FrontendChoices
    }

    if ($BackendChoice -eq "none" -and $FrontendChoice -eq "none") {
        Write-Host "[ERROR] You must start at least one of backend or frontend."
        exit 1
    }
}

function Update-FrontendRoutingDefaults {
    $DefaultExternalHttp = "http://127.0.0.1:$script:BackendPort"
    $DefaultExternalWs = "ws://127.0.0.1:$script:BackendPort"
    $DefaultFlutterHttp = "http://localhost:$script:BackendPort"
    $DefaultFlutterWs = "ws://localhost:$script:BackendPort"
    if (-not $ReactApiBaseUrlExplicit) { $script:ReactApiBaseUrl = $DefaultExternalHttp }
    if (-not $ReactWsBaseUrlExplicit) { $script:ReactWsBaseUrl = $DefaultExternalWs }
    if (-not $ApiBaseUrlExplicit) {
        $script:ApiBaseUrl = $DefaultFlutterHttp
        [Environment]::SetEnvironmentVariable("API_BASE_URL", $script:ApiBaseUrl, "Process")
    }
    if (-not $WsBaseUrlExplicit) {
        $script:WsBaseUrl = $DefaultFlutterWs
        [Environment]::SetEnvironmentVariable("WS_BASE_URL", $script:WsBaseUrl, "Process")
    }
    [Environment]::SetEnvironmentVariable("REACT_API_BASE_URL", $script:ReactApiBaseUrl, "Process")
    [Environment]::SetEnvironmentVariable("REACT_WS_BASE_URL", $script:ReactWsBaseUrl, "Process")

    $script:FrontendOrigin = ""
    switch ($FrontendChoice) {
        "react" {
            $script:FrontendOrigin = $script:ReactDevUrl
            break
        }
        "flutter" {
            $script:FrontendOrigin = $FlutterWebUrl
            if (-not $FlutterUrlExplicit) {
                [Environment]::SetEnvironmentVariable("FLUTTER_URL", $FlutterWebUrl, "Process")
            }
            break
        }
    }
    if (-not $FrontendUrlExplicit -and -not [string]::IsNullOrWhiteSpace($script:FrontendOrigin)) {
        [Environment]::SetEnvironmentVariable("FRONTEND_URL", $script:FrontendOrigin, "Process")
    }
    if (-not $BrowserUrlExplicit -and -not [string]::IsNullOrWhiteSpace($script:FrontendOrigin)) {
        $script:BrowserUrl = $script:FrontendOrigin
        [Environment]::SetEnvironmentVariable("BROWSER_URL", $script:BrowserUrl, "Process")
    } elseif ($BrowserUrlExplicit) {
        $script:BrowserUrl = Get-EnvValue "BROWSER_URL"
    }
}

function Get-EffectiveBackendHealthUrl {
    if ($BackendHealthUrlExplicit) { return $BackendHealthUrl }
    switch ($BackendChoice) {
        "go" { return "http://127.0.0.1:$script:BackendPort/api/actuator/health" }
        "quarkus" { return "http://127.0.0.1:$script:BackendPort/readyz" }
        "cloud" { return "http://127.0.0.1:$script:BackendPort/actuator/health" }
        default { return "http://127.0.0.1:$script:BackendPort/actuator/health" }
    }
}

function Write-StartupSummary {
    $summary = @(
        "Final Assignment startup run",
        "Run ID: $StartupRunId",
        "Started at: $StartupRunId $(Get-Date -Format HH:mm:ss.fff)",
        "Root: $RootDir",
        "Log directory: $StartupLogDir",
        "Backend choice: $BackendChoice",
        "Frontend choice: $FrontendChoice",
        "Spring directory: $SpringDir",
        "Go directory: $GoDir",
        "Quarkus directory: $QuarkusDir",
        "Cloud directory: $CloudDir",
        "Flutter directory: $FlutterDir",
        "React directory: $ReactDir",
        "START_LOCAL_SERVICES=$StartLocalServices",
        "STOP_LOCAL_SERVICES_ON_EXIT=$StopLocalServicesOnExit",
        "STOP_DOCKER_ON_EXIT=$StopDockerOnExit",
        "STOP_OLLAMA_ON_EXIT=$StopOllamaOnExit",
        "BACKEND_PROFILE=$BackendProfile",
        "BACKEND_PORT=$BackendPort",
        "BACKEND_PORT_EXPLICIT=$BackendPortExplicit",
        "BACKEND_INTERNAL_PORT=$BackendInternalPort",
        "GO_BACKEND_FALLBACK_PORTS=$GoBackendFallbackPorts",
        "GOCACHE=$GoBuildCache",
        "GO_BACKEND_BINARY=$GoBackendBinary",
        "BACKEND_HEALTH_URL=$BackendHealthUrl",
        "EFFECTIVE_BACKEND_HEALTH_URL=$(Get-EffectiveBackendHealthUrl)",
        "BACKEND_WAIT_SECONDS=$BackendWaitSeconds",
        "BACKEND_HEALTH_WAIT_SECONDS=$BackendHealthWaitSeconds",
        "FRONTEND_WAIT_SECONDS=$FrontendWaitSeconds",
        "SPRING_DATASOURCE_URL=$env:SPRING_DATASOURCE_URL",
        "SPRING_DATASOURCE_USERNAME=$env:SPRING_DATASOURCE_USERNAME",
        "SPRING_DATASOURCE_PASSWORD=<redacted>",
        "SPRING_DATA_REDIS_HOST=$env:SPRING_DATA_REDIS_HOST",
        "SPRING_DATA_REDIS_PORT=$env:SPRING_DATA_REDIS_PORT",
        "REDPANDA_KAFKA_HOST_PORT=$RedpandaKafkaHostPort",
        "REDPANDA_KAFKA_HOST_PORT_EXPLICIT=$RedpandaKafkaHostPortExplicit",
        "REDPANDA_KAFKA_FALLBACK_PORTS=$RedpandaKafkaFallbackPorts",
        "SPRING_KAFKA_BOOTSTRAP_SERVERS=$env:SPRING_KAFKA_BOOTSTRAP_SERVERS",
        "KAFKA_BOOTSTRAP_SERVERS=$env:KAFKA_BOOTSTRAP_SERVERS",
        "QUARKUS_KAFKA_BOOTSTRAP_SERVERS=$env:QUARKUS_KAFKA_BOOTSTRAP_SERVERS",
        "APP_ENV=$AppEnv",
        "API_BASE_URL=$ApiBaseUrl",
        "WS_BASE_URL=$WsBaseUrl",
        "FRONTEND_URL=$env:FRONTEND_URL",
        "FLUTTER_URL=$env:FLUTTER_URL",
        "FLUTTER_DEVICE=$FlutterDevice",
        "FLUTTER_ARGS=$FlutterArgs",
        "FLUTTER_WEB_RELEASE=$FlutterWebRelease",
        "FLUTTER_WAIT_SECONDS=$FlutterWaitSeconds",
        "FLUTTER_WEB_URL=$FlutterWebUrl",
        "REACT_DEV_URL=$ReactDevUrl",
        "REACT_DEV_URL_EXPLICIT=$ReactDevUrlExplicit",
        "REACT_FALLBACK_PORTS=$ReactFallbackPorts",
        "REACT_API_BASE_URL=$ReactApiBaseUrl",
        "REACT_API_BASE_URL_EXPLICIT=$ReactApiBaseUrlExplicit",
        "REACT_WS_BASE_URL=$ReactWsBaseUrl",
        "REACT_WS_BASE_URL_EXPLICIT=$ReactWsBaseUrlExplicit",
        "BROWSER_URL=$BrowserUrl",
        "BROWSER_URL_EXPLICIT=$BrowserUrlExplicit"
    )
    Set-Content -LiteralPath $StartupLog -Encoding ASCII -Value $summary
}

function Get-ExecutablePath([string]$Configured, [string[]]$Candidates, [string]$FallbackPath, [string]$Name) {
    if (-not [string]::IsNullOrWhiteSpace($Configured)) {
        if (Test-Path -LiteralPath $Configured) { return (Resolve-Path -LiteralPath $Configured).Path }
        $found = Get-Command $Configured -ErrorAction SilentlyContinue
        if ($found) { return $found.Source }
        throw "$Name command was not found or is not executable: $Configured"
    }
    foreach ($candidate in $Candidates) {
        $found = Get-Command $candidate -ErrorAction SilentlyContinue
        if ($found) { return $found.Source }
    }
    if (-not [string]::IsNullOrWhiteSpace($FallbackPath) -and (Test-Path -LiteralPath $FallbackPath)) {
        return (Resolve-Path -LiteralPath $FallbackPath).Path
    }
    throw "$Name command was not found in PATH."
}

function Show-FileTail([string]$Path, [int]$Lines = 80) {
    Write-Host ""
    Write-Host "----- $Path (last $Lines lines) -----"
    if (Test-Path -LiteralPath $Path) {
        Get-Content -LiteralPath $Path -Tail $Lines -ErrorAction SilentlyContinue
    } else {
        Write-Host "[missing] $Path"
    }
    Write-Host "----- end $Path -----"
}

function Show-PortDiagnostics {
    Write-Host ""
    Write-Host "----- Port diagnostics -----"
    $reactPort = (Get-ReactDevUrlParts $ReactDevUrl).Port
    $flutterPort = (Get-FlutterWebUrlParts $FlutterWebUrl).Port
    $ports = @($BackendPort, $BackendInternalPort, $flutterPort, $reactPort, $RedpandaKafkaHostPort, 6379, 9200) | Select-Object -Unique
    foreach ($port in $ports) {
        $connections = Get-NetTCPConnection -LocalPort $port -State Listen -ErrorAction SilentlyContinue
        foreach ($connection in $connections) {
            $process = Get-Process -Id $connection.OwningProcess -ErrorAction SilentlyContinue
            $name = if ($process) { $process.ProcessName } else { "unknown" }
            $endpoint = "{0}:{1}" -f $connection.LocalAddress, $connection.LocalPort
            Write-Host ("{0} PID={1} Process={2}" -f $endpoint, $connection.OwningProcess, $name)
        }
    }
    Write-Host "----- end Port diagnostics -----"
}

function Show-DockerState {
    if (-not (Get-Command docker -ErrorAction SilentlyContinue)) { return }
    Write-Host ""
    Write-Host "----- Docker compose services -----"
    $previousPreference = $ErrorActionPreference
    try {
        $ErrorActionPreference = "Continue"
        & docker compose -f $ComposeFile ps 2>$null | ForEach-Object { Write-Host $_ }
    } catch {
        Write-Host "Docker status unavailable: $($_.Exception.Message)"
    } finally {
        $ErrorActionPreference = $previousPreference
    }
    Write-Host "----- end Docker compose services -----"
}

function Show-FailureContext {
    Write-Host ""
    Write-Host "Startup log directory: $StartupLogDir"
    Show-FileTail $StartupLog 80
    Show-FileTail $BackendLog 120
    Show-FileTail $BackendErrLog 120
    Show-FileTail $FlutterPubLog 80
    Show-FileTail $FlutterPubErrLog 80
    Show-FileTail $FrontendLog 120
    Show-FileTail $FrontendErrLog 120
    Show-PortDiagnostics
    Show-DockerState
}

function Fail([string]$Message) {
    Write-Host ""
    Write-Host "[ERROR] $Message"
    Add-Content -LiteralPath $StartupLog -Encoding ASCII -Value "[$StartupRunId $(Get-Date -Format HH:mm:ss.fff)] [ERROR] $Message"
    Show-FailureContext
    $script:FailureContextShown = $true
    $script:ExitCode = 1
    throw $Message
}

function Invoke-HttpOk([string]$Url) {
    $curl = Get-Command curl.exe -ErrorAction SilentlyContinue
    if (-not $curl) { $curl = Get-Command curl -ErrorAction SilentlyContinue }
    if ($curl) {
        $previousPreference = $ErrorActionPreference
        try {
            $ErrorActionPreference = "Continue"
            & $curl.Source -fsS --max-time 10 $Url > $null 2> $null
            return $LASTEXITCODE -eq 0
        } catch {
            return $false
        } finally {
            $ErrorActionPreference = $previousPreference
        }
    }
    try {
        $response = Invoke-WebRequest -UseBasicParsing $Url -TimeoutSec 10
        return $response.StatusCode -ge 200 -and $response.StatusCode -lt 300
    } catch {
        return $false
    }
}

function Test-BackendStartedByThisRun {
    if ($BackendChoice -ne "go") { return $true }

    $marker = "Go backend started on http://localhost:$BackendPort"
    foreach ($path in @($BackendLog, $BackendErrLog)) {
        if (-not (Test-Path -LiteralPath $path)) { continue }
        $content = Get-Content -LiteralPath $path -Raw -ErrorAction SilentlyContinue
        if ($null -ne $content -and $content.Contains($marker)) { return $true }
    }
    return $false
}

function Get-ChildProcessIds([int]$ProcessId) {
    @(Get-CimInstance Win32_Process -Filter "ParentProcessId=$ProcessId" -ErrorAction SilentlyContinue | ForEach-Object { [int]$_.ProcessId })
}

function Start-RunnerProcess([string]$RunnerPath, [string]$WorkingDirectory) {
    $psi = [System.Diagnostics.ProcessStartInfo]::new()
    $psi.FileName = "cmd.exe"
    $psi.Arguments = "/d /c call `"$RunnerPath`""
    $psi.WorkingDirectory = $WorkingDirectory
    $psi.UseShellExecute = $false
    $psi.CreateNoWindow = $true
    return [System.Diagnostics.Process]::Start($psi)
}

# Firefox cannot render Flutter Web's debug (DDC) builds — the page loads but
# the canvas stays blank. Flutter Web officially recommends Chrome/Edge. When the
# system default browser is Firefox we therefore fall back to an installed
# Chromium browser instead of opening the blank tab. Set BROWSER_OVERRIDE to
# "firefox" to keep Firefox, "chrome"/"edge" to force one, or "default" to skip
# the fallback and always use the OS default.
function Get-InstalledBrowserPath([string]$Kind) {
    $candidates = switch ($Kind) {
        "chrome" {
            @(
                (Join-Path $env:ProgramFiles "Google\Chrome\Application\chrome.exe"),
                (Join-Path ([Environment]::GetEnvironmentVariable("ProgramFiles(x86)")) "Google\Chrome\Application\chrome.exe"),
                (Join-Path $env:LOCALAPPDATA "Google\Chrome\Application\chrome.exe")
            )
        }
        "edge" {
            @(
                (Join-Path ([Environment]::GetEnvironmentVariable("ProgramFiles(x86)")) "Microsoft\Edge\Application\msedge.exe"),
                (Join-Path $env:ProgramFiles "Microsoft\Edge\Application\msedge.exe")
            )
        }
        "firefox" {
            @(
                (Join-Path $env:ProgramFiles "Mozilla Firefox\firefox.exe"),
                (Join-Path ([Environment]::GetEnvironmentVariable("ProgramFiles(x86)")) "Mozilla Firefox\firefox.exe")
            )
        }
        default { @() }
    }
    foreach ($candidate in $candidates) {
        if (Test-Path -LiteralPath $candidate) { return $candidate }
    }
    return $null
}

function Get-DefaultBrowserProcessName {
    # Read the OS default browser from the registry UserChoice. Falls back to
    # "chrome" if the key cannot be read (older Windows without UserChoice).
    $userChoicePath = "HKCU:\Software\Microsoft\Windows\Shell\Associations\UrlAssociations\http\UserChoice"
    try {
        $progId = (Get-ItemProperty -Path $userChoicePath -ErrorAction Stop).ProgId
        if ($progId -match "Firefox") { return "firefox" }
        if ($progId -match "Chrome") { return "chrome" }
        if ($progId -match "Edge") { return "edge" }
        # Unknown ProgId (e.g. a custom handler). Best-effort by name.
        return $progId.ToLowerInvariant()
    } catch {
        return "chrome"
    }
}

function Open-FrontendInBrowser {
    if ($OpenBrowser -ine "true") {
        Write-Log "Skipping browser launch because OPEN_BROWSER=$OpenBrowser."
        return
    }

    $browserKind = $BrowserOverride.ToLowerInvariant()
    if ($browserKind -notin @("auto", "default", "chrome", "edge", "firefox")) {
        Write-Log "Unknown BROWSER_OVERRIDE='$BrowserOverride'; treating as 'auto'."
        $browserKind = "auto"
    }

    $launchTarget = $BrowserUrl
    $launchLabel = "default browser"
    $explicitExe = $null

    if ($browserKind -eq "auto") {
        $defaultName = Get-DefaultBrowserProcessName
        if ($defaultName -eq "firefox") {
            # Firefox default + Flutter Web debug = blank page. Prefer Chrome/Edge.
            $chrome = Get-InstalledBrowserPath "chrome"
            $edge = Get-InstalledBrowserPath "edge"
            if ($chrome) {
                $explicitExe = $chrome
                $launchLabel = "Google Chrome (Firefox default; Flutter Web debug is blank in Firefox)"
            } elseif ($edge) {
                $explicitExe = $edge
                $launchLabel = "Microsoft Edge (Firefox default; Flutter Web debug is blank in Firefox)"
            } else {
                Write-Log "Default browser is Firefox and no Chrome/Edge found; opening in Firefox anyway (Flutter Web debug may render blank)."
            }
        }
        # chrome/edge default: keep the OS default (no need to locate an exe).
    } elseif ($browserKind -in @("chrome", "edge", "firefox")) {
        $explicitExe = Get-InstalledBrowserPath $browserKind
        if (-not $explicitExe) {
            Write-Log "BROWSER_OVERRIDE=$BrowserOverride but '$browserKind' is not installed; falling back to default browser."
        } else {
            $launchLabel = $browserKind
        }
    }
    # "default": no override.

    try {
        if ($explicitExe) {
            Start-Process -FilePath $explicitExe -ArgumentList $launchTarget -ErrorAction Stop | Out-Null
            Write-Log "Opened frontend in ${launchLabel}: $launchTarget"
        } else {
            Start-Process $launchTarget -ErrorAction Stop | Out-Null
            Write-Log "Opened frontend in ${launchLabel}: $launchTarget"
        }
    } catch {
        Write-Log "Frontend is ready at $BrowserUrl, but the browser could not be opened automatically: $($_.Exception.Message)"
    }
}

function Stop-ProcessTree([int]$ProcessId, [string]$Name) {
    if ($ProcessId -le 0) { return }
    $process = Get-Process -Id $ProcessId -ErrorAction SilentlyContinue
    if (-not $process) { return }
    foreach ($childId in Get-ChildProcessIds $ProcessId) {
        Stop-ProcessTree -ProcessId $childId -Name "$Name child"
    }
    Write-Log "Stopping $Name process tree at PID $ProcessId..."
    Stop-Process -Id $ProcessId -Force -ErrorAction SilentlyContinue
}

function Stop-ProcessByExecutablePath([string]$ExecutablePath, [string]$Name) {
    if ([string]::IsNullOrWhiteSpace($ExecutablePath) -or -not (Test-Path -LiteralPath $ExecutablePath)) { return }

    $resolvedPath = (Resolve-Path -LiteralPath $ExecutablePath -ErrorAction SilentlyContinue).Path
    if ([string]::IsNullOrWhiteSpace($resolvedPath)) { return }

    foreach ($process in @(Get-Process -ErrorAction SilentlyContinue)) {
        $processPath = $null
        try { $processPath = $process.Path } catch { $processPath = $null }
        if ($processPath -eq $resolvedPath) {
            Stop-ProcessTree -ProcessId $process.Id -Name $Name
        }
    }
}

function Test-OwnedProjectProcess([string]$ProcessName, [string]$CommandLine, [string]$ExecutablePath) {
    $haystack = @($ProcessName, $CommandLine, $ExecutablePath) -join " "
    if ([string]::IsNullOrWhiteSpace($haystack)) { return $false }

    $startupRoot = Join-Path $RootDir "artifacts\startup"
    if ($ProcessName -match '(?i)^go-backend(\.exe)?$') {
        if (-not [string]::IsNullOrWhiteSpace($ExecutablePath) -and $ExecutablePath.StartsWith($startupRoot, [System.StringComparison]::OrdinalIgnoreCase)) {
            return $true
        }
        if ($CommandLine -like "*\artifacts\startup\*" -or $CommandLine -like "*/artifacts/startup/*") {
            return $true
        }
    }

    $rootEsc = [regex]::Escape($RootDir)
    if ($haystack -notmatch $rootEsc) { return $false }

    return $haystack -match "finalAssignmentBackend|final_assignment_backend_go|final_assignment_backend_quarkus|finalAssignmentCloud|final_assignment_front_react|final_assignment_front|artifacts\\startup|artifacts/startup"
}

function Stop-StaleStartupGoBackends {
    $startupRoot = Join-Path $RootDir "artifacts\startup"
    if (-not (Test-Path -LiteralPath $startupRoot)) { return }

    foreach ($process in @(Get-Process -ErrorAction SilentlyContinue)) {
        if ($process.ProcessName -notmatch '(?i)^go-backend$') { continue }
        $processPath = $null
        try { $processPath = $process.Path } catch { $processPath = $null }
        if ([string]::IsNullOrWhiteSpace($processPath)) { continue }
        if ($processPath.StartsWith($startupRoot, [System.StringComparison]::OrdinalIgnoreCase)) {
            Write-Log "Stopping leftover Go backend $($process.Id) ($processPath)..."
            Stop-ProcessTree -ProcessId $process.Id -Name "Stale Go backend"
        }
    }
}

function Clear-StaleProjectListenersOnPort([int]$Port, [string]$Role) {
    $listeners = @(Get-PortListenerSummaries -Port $Port)
    foreach ($listener in $listeners) {
        $exePath = ""
        if ($listener.PSObject.Properties.Name -contains "ExecutablePath") {
            $exePath = [string]$listener.ExecutablePath
        }
        if (Test-OwnedProjectProcess -ProcessName $listener.ProcessName -CommandLine $listener.CommandLine -ExecutablePath $exePath) {
            Write-Log "Port $Port is held by leftover $Role $($listener.ProcessName) (PID $($listener.ProcessId)); stopping it."
            Stop-ProcessTree -ProcessId $listener.ProcessId -Name "Stale $Role"
        }
    }
}

function Clear-StaleProjectProcesses {
    if ($ClearStaleProjectProcesses -ine "true") { return }

    Write-Log "Clearing leftover project processes from previous runs..."
    Stop-StaleStartupGoBackends

    $ports = New-Object "System.Collections.Generic.List[int]"
    foreach ($port in @([int]$BackendPort, [int]$BackendInternalPort)) {
        if ($port -gt 0 -and -not $ports.Contains($port)) { [void]$ports.Add($port) }
    }
    foreach ($fallback in @((Get-EnvValue "GO_BACKEND_FALLBACK_PORTS" "18080,18081,18082") -split '[,;\s]+')) {
        if ($fallback -match '^\d+$') {
            $value = [int]$fallback
            if ($value -gt 0 -and -not $ports.Contains($value)) { [void]$ports.Add($value) }
        }
    }
    foreach ($port in $ports) {
        Clear-StaleProjectListenersOnPort -Port $port -Role "backend"
    }

    # Cloud services listen on their own ports (auth 8081, user 18082, ...). A leftover
    # instance blocks the next start, so clear them from the shared Cloud port table.
    foreach ($port in @(Get-CloudServicePorts)) {
        Clear-StaleProjectListenersOnPort -Port $port -Role "cloud service"
    }

    $reactPorts = @()
    $reactPort = 5173
    if ($ReactDevUrl -match ':(\d+)(?:/|$)') { $reactPort = [int]$Matches[1] }
    $reactPorts += $reactPort
    foreach ($fallback in @((Get-EnvValue "REACT_FALLBACK_PORTS" "15173,4173,51730") -split '[,;\s]+')) {
        if ($fallback -match '^\d+$') { $reactPorts += [int]$fallback }
    }
    foreach ($port in @($reactPorts | Select-Object -Unique)) {
        Clear-StaleProjectListenersOnPort -Port $port -Role "React frontend"
    }

    $flutterPorts = @()
    $flutterPort = 3000
    if ($FlutterArgs -match "--web-port[= ]\s*(\d+)") { $flutterPort = [int]$Matches[1] }
    elseif ($FlutterWebUrl -match ':(\d+)(?:/|$)') { $flutterPort = [int]$Matches[1] }
    $flutterPorts += $flutterPort
    foreach ($fallback in @((Get-EnvValue "FLUTTER_FALLBACK_PORTS" "13000,3001,24678") -split '[,;\s]+')) {
        if ($fallback -match '^\d+$') { $flutterPorts += [int]$fallback }
    }
    foreach ($port in @($flutterPorts | Select-Object -Unique)) {
        if ($ClearStaleFlutterPort -ieq "true") {
            Clear-StaleFlutterOnPort -Address "127.0.0.1" -Port $port
        }
        Clear-StaleProjectListenersOnPort -Port $port -Role "Flutter frontend"
    }
}


# Detect and stop stale Flutter web-server processes that still hold the Flutter
# web port open (e.g. from a previous `flutter run -d web-server` that was not
# cleaned up). Only processes whose command line matches a Flutter web-server run
# are killed; any other process holding the port is reported, never force-killed.
function Clear-StaleFlutterOnPort([string]$Address, [int]$Port) {
    $connections = Get-NetTCPConnection -LocalPort $Port -State Listen -ErrorAction SilentlyContinue | Where-Object {
        $_.LocalAddress -in @($Address, "0.0.0.0", "::", "[::]") -or $_.LocalAddress -eq "0:0:0:0:0:0:0:0"
    }
    if (-not $connections) { return }

    # `flutter run` accepts the port/address both as "--flag value" (what this
    # script's own $FlutterArgs default produces) and as "--flag=value". Match
    # either so a stale web-server from either form is recognised and killed.
    $runPattern = "run\s+-d\s+web-server.*--web-port[= ]\s*$Port"
    foreach ($conn in $connections) {
        $process = Get-CimInstance Win32_Process -Filter "ProcessId=$($conn.OwningProcess)" -ErrorAction SilentlyContinue
        if (-not $process) { continue }
        $cmdLine = $process.CommandLine
        if ($cmdLine -match "flutter" -and $cmdLine -match $runPattern) {
            Write-Log "Port $Port is held by a stale Flutter web-server process (PID $($process.ProcessId)); stopping it before starting Flutter."
            Stop-ProcessTree -ProcessId $conn.OwningProcess -Name "Stale Flutter web-server"
        } else {
            $name = $process.Name
            Write-Log "Port $Port is already in use by $name (PID $($conn.OwningProcess)). Not stopping it because it does not look like a stale Flutter web-server. Flutter startup may fail. Command line: $cmdLine"
        }
    }
}

function Get-CloudServicePorts {
    $cloudPorts = @()
    foreach ($name in @("CLOUD_AUTH_PORT","CLOUD_USER_PORT","CLOUD_TRAFFIC_PORT","CLOUD_AUDIT_PORT","CLOUD_SYSTEM_PORT","CLOUD_AI_PORT","CLOUD_RAG_PORT")) {
        $raw = Get-EnvValue $name
        if ($raw -match '^\d+$') { $cloudPorts += [int]$raw }
    }
    foreach ($fallback in @(8081, 18082, 18083, 8084, 18085, 18086, 18088, 8085, 8086, 8087, 8088)) {
        if ($cloudPorts -notcontains $fallback) { $cloudPorts += $fallback }
    }
    return @($cloudPorts | Select-Object -Unique)
}

function Get-BackendListenPorts {
    switch ($BackendChoice) {
        "go" { return @([int]$BackendPort) }
        "spring" { return @([int]$BackendPort, [int]$BackendInternalPort) }
        "quarkus" { return @([int]$BackendPort, [int]$BackendInternalPort) }
        "cloud" {
            $cloudPorts = @([int]$BackendPort)
            $cloudPorts += @(Get-CloudServicePorts)
            return @($cloudPorts | Select-Object -Unique)
        }
        default { return @() }
    }
}

function Get-PortListenerSummaries([int]$Port) {
    $connections = @(Get-NetTCPConnection -LocalPort $Port -State Listen -ErrorAction SilentlyContinue)
    $listenerRows = @()
    foreach ($connection in $connections) {
        $listenerRows += [pscustomobject]@{
            LocalAddress = $connection.LocalAddress
            LocalPort = $connection.LocalPort
            ProcessId = [int]$connection.OwningProcess
        }
    }
    if ($listenerRows.Count -eq 0) {
        $listenerRows = @(Get-NetstatListenRows -Port $Port)
    }

    foreach ($listenerRow in $listenerRows) {
        $process = Get-CimInstance Win32_Process -Filter "ProcessId=$($listenerRow.ProcessId)" -ErrorAction SilentlyContinue
        $fallbackProcess = Get-Process -Id $listenerRow.ProcessId -ErrorAction SilentlyContinue
        $name = if ($process) { $process.Name } elseif ($fallbackProcess) { $fallbackProcess.ProcessName } else { "unknown" }
        $cmdLine = if ($process -and $process.CommandLine) { $process.CommandLine } else { "" }
        $exePath = ""
        if ($fallbackProcess) {
            try { $exePath = [string]$fallbackProcess.Path } catch { $exePath = "" }
        }
        [pscustomobject]@{
            LocalAddress = $listenerRow.LocalAddress
            LocalPort = $listenerRow.LocalPort
            ProcessId = $listenerRow.ProcessId
            ProcessName = $name
            CommandLine = $cmdLine
            ExecutablePath = $exePath
        }
    }
}

function Assert-BackendPortsAvailable {
    foreach ($port in (@(Get-BackendListenPorts) | Select-Object -Unique)) {
        $listeners = @(Get-PortListenerSummaries -Port ([int]$port))
        if ($listeners.Count -gt 0) {
            foreach ($listener in $listeners) {
                $endpoint = "{0}:{1}" -f $listener.LocalAddress, $listener.LocalPort
                $message = "Backend port $port is already in use before starting $BackendChoice ($endpoint PID=$($listener.ProcessId) Process=$($listener.ProcessName))"
                if (-not [string]::IsNullOrWhiteSpace($listener.CommandLine)) { $message = "$message CommandLine: $($listener.CommandLine)" }
                Write-Log $message
            }
            Fail "Backend port $port is unavailable before starting backend ($BackendChoice). Stop that process first, or choose -b none if you intentionally want to reuse an existing backend."
        }

        if (-not (Test-TcpPortBindable ([int]$port))) {
            Write-Log "Backend port $port is not bindable, but no listening process was found. It may be reserved by the OS."
            Fail "Backend port $port is unavailable before starting backend ($BackendChoice). Stop that process first, or choose -b none if you intentionally want to reuse an existing backend."
        }
    }
}

function Stop-LocalDependencies {
    if ($StopOllamaOnExit -ieq "true" -and (Test-Path -LiteralPath $OllamaPidFile)) {
        $pidText = (Get-Content -LiteralPath $OllamaPidFile -ErrorAction SilentlyContinue | Select-Object -First 1)
        if ($pidText -match '^\d+$') {
            Stop-ProcessTree -ProcessId ([int]$pidText) -Name "Ollama"
        }
    }

    if ($StopDockerOnExit -ieq "true" -and (Get-Command docker -ErrorAction SilentlyContinue) -and (Test-Path -LiteralPath $ComposeFile)) {
        Write-Log "Stopping Docker Compose services from $ComposeFile..."
        $previousPreference = $ErrorActionPreference
        try {
            $ErrorActionPreference = "Continue"
            & docker compose -f $ComposeFile down --remove-orphans *> $EnvStopLog
            if ($LASTEXITCODE -ne 0) {
                Write-Log "Docker Compose cleanup exited with code $LASTEXITCODE. See $EnvStopLog"
            } else {
                Write-Log "Docker Compose services stopped. Log: $EnvStopLog"
            }
        } catch {
            Write-Log "Docker Compose cleanup failed: $($_.Exception.Message). See $EnvStopLog"
        } finally {
            $ErrorActionPreference = $previousPreference
        }
    }
}

function Cleanup {
    if ($script:CleanupStarted) { return }
    $script:CleanupStarted = $true
    Write-Log "Cleanup started."
    if ($script:FrontendProcess -and -not $script:FrontendProcess.HasExited) {
        Stop-ProcessTree -ProcessId $script:FrontendProcess.Id -Name "Frontend"
    }
    if ($script:BackendProcess -and -not $script:BackendProcess.HasExited) {
        Stop-ProcessTree -ProcessId $script:BackendProcess.Id -Name "Backend"
    }
    if ($BackendChoice -eq "go") {
        Stop-ProcessByExecutablePath -ExecutablePath $GoBackendBinary -Name "Go backend binary"
    }
    Stop-StaleStartupGoBackends
    if ($StartLocalServices -ieq "true" -and $StopLocalServicesOnExit -ieq "true") {
        Stop-LocalDependencies
    } else {
        Write-Log "Skipping dependency cleanup. START_LOCAL_SERVICES=$StartLocalServices STOP_LOCAL_SERVICES_ON_EXIT=$StopLocalServicesOnExit"
    }
    Write-Log "Cleanup completed."
}

if ($stopOnly) {
    Write-Log "Stop-only mode: clearing leftover project processes."
    Clear-StaleProjectProcesses
    if ($StartLocalServices -ieq "true" -and $StopLocalServicesOnExit -ieq "true") {
        Stop-LocalDependencies
    } else {
        Write-Log "Skipping dependency cleanup. START_LOCAL_SERVICES=$StartLocalServices STOP_LOCAL_SERVICES_ON_EXIT=$StopLocalServicesOnExit"
    }
    Write-Log "Stop completed."
    exit 0
}

# ---- backend launcher builders ---------------------------------------------

function New-SpringRunner {
    param([string]$RunnerPath)
    $MavenHome = Get-EnvValue "MAVEN_HOME"
    $MavenFallback = if ([string]::IsNullOrWhiteSpace($MavenHome)) { "" } else { Join-Path $MavenHome "bin\mvn.cmd" }
    $MvnCmd = Get-ExecutablePath -Configured (Get-EnvValue "MVN_CMD") -Candidates @("mvn.cmd", "mvn") -FallbackPath $MavenFallback -Name "Maven"
    $env:MVN_CMD = $MvnCmd
    Write-Log "Using Maven: $MvnCmd"
    Set-Content -LiteralPath $RunnerPath -Encoding ASCII -Value @(
        "@echo off",
        "cd /d `"$SpringDir`"",
        "set SERVER_PORT=$BackendInternalPort",
        "set NETWORK_SERVER_PORT=$BackendPort",
        "set BACKEND_URL=http://127.0.0.1",
        "set BACKEND_PORT=$BackendInternalPort",
        "call `"$MvnCmd`" spring-boot:run -Dspring-boot.run.profiles=$BackendProfile -Dspring-boot.run.jvmArguments=-Dspring.devtools.restart.enabled=false $env:BACKEND_ARGS 1> `"$BackendLog`" 2> `"$BackendErrLog`"",
        "exit /b %ERRORLEVEL%"
    )
    return $true
}

function New-GoRunner {
    param([string]$RunnerPath)
    $GoCmd = Get-ExecutablePath -Configured (Get-EnvValue "GO_CMD") -Candidates @("go") -FallbackPath "" -Name "Go"
    $env:GO_CMD = $GoCmd
    Write-Log "Using Go: $GoCmd"
    # Use the compose-managed localhost services (Redis/Kafka/Elasticsearch)
    # instead of letting the Go app spin up unmanaged Testcontainers.
    # REDIS_ENABLED=false keeps the backend fully bootable even when the
    # compose stack is skipped, without the app crashing on a missing Redis.
    Set-Content -LiteralPath $RunnerPath -Encoding ASCII -Value @(
        "@echo off",
        "cd /d `"$GoDir`"",
        "set REDIS_HOST=localhost",
        "set REDIS_PORT=6379",
        "set REDIS_ENABLED=false",
        "set KAFKA_BOOTSTRAP_SERVERS=$env:KAFKA_BOOTSTRAP_SERVERS",
        "set ELASTICSEARCH_URL=http://localhost:9200",
        "set GO_DOCKER_SERVICES_ENABLED=false",
        "set MYSQL_DATABASE=traffic",
        "set PORT=$BackendPort",
        "set GOCACHE=$GoBuildCache",
        "call `"$GoCmd`" build -o `"$GoBackendBinary`" ./project/cmd/app 1> `"$BackendLog`" 2> `"$BackendErrLog`"",
        "if errorlevel 1 exit /b %ERRORLEVEL%",
        "call `"$GoBackendBinary`" 1>> `"$BackendLog`" 2>> `"$BackendErrLog`"",
        "exit /b %ERRORLEVEL%"
    )
    return $true
}

function New-QuarkusRunner {
    param([string]$RunnerPath)
    # Prefer the checked-in Gradle wrapper; fall back to a system gradle.
    $WrapperFallback = Join-Path $QuarkusDir "gradlew.bat"
    $GradleHome = Get-EnvValue "GRADLE_HOME"
    $GradleSystemFallback = if ([string]::IsNullOrWhiteSpace($GradleHome)) { "" } else { Join-Path $GradleHome "bin\gradle.bat" }
    $GradleCmd = Get-ExecutablePath -Configured (Get-EnvValue "GRADLE_CMD") -Candidates @("gradle.bat", "gradle") -FallbackPath $WrapperFallback -Name "Gradle"
    if (-not (Test-Path -LiteralPath $GradleCmd) -and -not [string]::IsNullOrWhiteSpace($GradleSystemFallback) -and (Test-Path -LiteralPath $GradleSystemFallback)) {
        $GradleCmd = $GradleSystemFallback
    }
    $env:GRADLE_CMD = $GradleCmd
    Write-Log "Using Gradle: $GradleCmd"
    # Reuse the JWT and datasource credentials the script already resolved for the
    # Spring backend. Quarkus reads these as QUARKUS_* env vars (SmallRye Config).
    # The JDBC URL below points at the shared traffic database, but the
    # username/password come from SPRING_DATASOURCE_USERNAME / _PASSWORD (default root).
    $JwtSecret = Get-EnvValue "JWT_SECRET" "dev-jwt-secret-key-for-local-startup-please-change-1234567890"
    if (-not [string]::IsNullOrWhiteSpace($JwtSecret) -and [string]::IsNullOrWhiteSpace((Get-EnvValue "JWT_SECRET_KEY"))) {
        [Environment]::SetEnvironmentVariable("JWT_SECRET_KEY", $JwtSecret, "Process")
    }
    $DbUser = Get-EnvValue "SPRING_DATASOURCE_USERNAME" "root"
    $DbPassword = Get-EnvValue "SPRING_DATASOURCE_PASSWORD"
    if ([string]::IsNullOrWhiteSpace($DbPassword)) { Fail 'MySQL password is required; set DB_PASSWORD or load scripts/use-local-mysql.ps1.' }
    Set-DefaultEnv "QUARKUS_DATASOURCE_PASSWORD" $DbPassword | Out-Null
    # ML-DSA / ML-KEM PQC 密钥本地开发可留空：应用在空值时生成临时密钥。
    # 在 runner .bat 里用单个空格占位（非空、但 isBlank 为真），让 Quarkus 配置
    # 校验视为"存在"，而应用的 isPresent() 返回 false 从而回退到临时密钥，
    # 避免启动时报 SRCFG00014 required。
    # All keys are set as environment variables (not -D system properties) so they
    # pass through the Gradle fork into the app JVM:
    #   - QUARKUS_LANGCHAIN4J_OLLAMA_DEVSERVICES_ENABLED=false is required at build
    #     time: otherwise quarkus-langchain4j-ollama starts a Testcontainers Ollama
    #     container and downloads llama3.2 during quarkusDev, blocking startup.
    #   - QUARKUS_HTTP_PORT=<internal 9080> / NETWORK_SERVER_PORT=<external 8080>:
    #     REST (JAX-RS) on the internal port, Vert.x WebSocket + /api + /q proxy
    #     (NetWorkHandler) on the single external port.
    #   - BACKEND_URL/BACKEND_PORT: the /api proxy target (the app's own REST server).
    #   - Datasource/Redis/Kafka/ES/JWT: with dev services and the RunDocker
    #     container auto-start disabled, these must come from the environment
    #     (SmallRye Config). DB is "traffic" on the local MySQL; Redis/Kafka/ES are
    #     the dev-compose services, used only when they are actually up.
    Set-Content -LiteralPath $RunnerPath -Encoding ASCII -Value @(
        "@echo off",
        "cd /d `"$QuarkusDir`"",
        "set QUARKUS_DEV_SERVICES_ENABLED=false",
        "set quarkus.dev-services.enabled=false",
        "set QUARKUS_ANALYTICS_DISABLED=true",
        "set QUARKUS_LANGCHAIN4J_OLLAMA_DEVSERVICES_ENABLED=false",
        "set QUARKUS_HTTP_PORT=$BackendInternalPort",
        "set NETWORK_SERVER_PORT=$BackendPort",
        "set BACKEND_URL=http://127.0.0.1",
        "set BACKEND_PORT=$BackendInternalPort",
        "rem JWT_SECRET_KEY is inherited from the parent process",
        "set `"QUARKUS_DATASOURCE_JDBC_URL=jdbc:mysql://localhost:3306/traffic?useSSL=false&serverTimezone=UTC&allowPublicKeyRetrieval=true`"",
        "set `"QUARKUS_DATASOURCE_USERNAME=$DbUser`"",
        "rem QUARKUS_DATASOURCE_PASSWORD is inherited from the parent process",
        "set QUARKUS_REDIS_HOSTS=redis://localhost:6379",
        "set KAFKA_BOOTSTRAP_SERVERS=$env:KAFKA_BOOTSTRAP_SERVERS",
        "set QUARKUS_KAFKA_BOOTSTRAP_SERVERS=$env:QUARKUS_KAFKA_BOOTSTRAP_SERVERS",
        "set ELASTICSEARCH_HOST=http://localhost:9200",
        "set `"JWT_ML_DSA_PRIVATE_KEY= `"",
        "set `"JWT_ML_DSA_PUBLIC_KEY= `"",
        "set `"JWT_ML_KEM_PRIVATE_KEY= `"",
        "set `"JWT_ML_KEM_PUBLIC_KEY= `"",
        "call `"$GradleCmd`" quarkusDev 1> `"$BackendLog`" 2> `"$BackendErrLog`"",
        "exit /b %ERRORLEVEL%"
    )
    return $true
}

function New-CloudRunner {
    param([string]$RunnerPath)
    if (-not (Test-Path -LiteralPath (Join-Path $CloudDir "pom.xml"))) { return $false }
    $MavenHome = Get-EnvValue "MAVEN_HOME"
    $MavenFallback = if ([string]::IsNullOrWhiteSpace($MavenHome)) { "" } else { Join-Path $MavenHome "bin\mvn.cmd" }
    $MvnCmd = Get-ExecutablePath -Configured (Get-EnvValue "MVN_CMD") -Candidates @("mvn.cmd", "mvn") -FallbackPath $MavenFallback -Name "Maven"
    $env:MVN_CMD = $MvnCmd
    Write-Log "Using Maven: $MvnCmd"
    Set-DefaultEnv "INTERNAL_SERVICE_TOKEN" "dev-internal-service-token-32bytes-ok" | Out-Null
    $JwtSecret = Get-EnvValue "JWT_SECRET" "dev-jwt-secret-key-for-local-startup-please-change-1234567890"
    if ([string]::IsNullOrWhiteSpace((Get-EnvValue "JWT_SECRET_KEY"))) {
        try {
            [Convert]::FromBase64String($JwtSecret) | Out-Null
            [Environment]::SetEnvironmentVariable("JWT_SECRET_KEY", $JwtSecret, "Process")
        } catch {
            $encoded = [Convert]::ToBase64String([Text.Encoding]::UTF8.GetBytes($JwtSecret))
            [Environment]::SetEnvironmentVariable("JWT_SECRET_KEY", $encoded, "Process")
        }
    }
    $cloudScript = Join-Path $ScriptDir "start-cloud-backend.ps1"
    if (-not (Test-Path -LiteralPath $cloudScript)) { Fail "Cloud startup script not found: $cloudScript" }
    $script:BackendHealthWaitSeconds = [Math]::Max($BackendHealthWaitSeconds, 420)
    Write-Log "Cloud one-click launcher: $cloudScript"
    Set-Content -LiteralPath $RunnerPath -Encoding ASCII -Value @(
        "@echo off",
        "cd /d `"$CloudDir`"",
        "set `"MVN_CMD=$MvnCmd`"",
        "powershell.exe -NoProfile -ExecutionPolicy Bypass -File `"$cloudScript`" -Wait -LogDir `"$StartupLogDir`" -Profile `"$BackendProfile`" -GatewayPort $BackendPort 1>> `"$BackendLog`" 2>> `"$BackendErrLog`"",
        "exit /b %ERRORLEVEL%"
    )
    return $true
}

# ---- frontend launcher builders --------------------------------------------

function New-FlutterRunner {
    param([string]$RunnerPath, [string]$PubRunnerPath)
    $FlutterFallback = Join-Path (Get-EnvValue "USERPROFILE") "Flutter\flutter\bin\flutter.bat"
    $FlutterCmd = Get-ExecutablePath -Configured (Get-EnvValue "FLUTTER_CMD") -Candidates @("flutter.bat", "flutter") -FallbackPath $FlutterFallback -Name "Flutter"
    $env:FLUTTER_CMD = $FlutterCmd
    Write-Log "Using Flutter: $FlutterCmd"
    Assert-BatSafeArgs $FlutterArgs "FLUTTER_ARGS"

    # Keep a non-ASCII path (e.g. %USERPROFILE% containing non-Latin characters)
    # intact: cmd.exe reads the active Windows code page, so write the
    # temporary runner files with the default encoding.
    Set-Content -LiteralPath $PubRunnerPath -Encoding Default -Value @("@echo off", "cd /d `"$FlutterDir`"", "call `"$FlutterCmd`" pub get 1> `"$FlutterPubLog`" 2> `"$FlutterPubErrLog`"", "exit /b %ERRORLEVEL%")
    $pubProcess = Start-RunnerProcess -RunnerPath $PubRunnerPath -WorkingDirectory $FlutterDir
    $pubProcess.WaitForExit()
    if ($pubProcess.ExitCode -ne 0) {
        Show-FileTail $FlutterPubLog 120
        Show-FileTail $FlutterPubErrLog 120
        Fail "flutter pub get failed with exit code $($pubProcess.ExitCode)."
    }
    Write-Log "flutter pub get completed. Log: $FlutterPubLog"

    # Release build renders reliably (web-server + DDC/debug blank-screen workaround).
    # Only applied for the Flutter web-server device; other devices (chrome, edge, ...)
    # keep their behavior and own browser lifecycle.
    $releaseFlag = ""
    if ($FlutterDevice -ieq "web-server" -and $FlutterWebRelease -ieq "true") {
        $releaseFlag = " --release"
    }
    $flutterCommand = if ([string]::IsNullOrWhiteSpace($FlutterDevice)) {
        "call `"$FlutterCmd`" run$releaseFlag --dart-define=APP_ENV=$AppEnv --dart-define=API_BASE_URL=$ApiBaseUrl --dart-define=WS_BASE_URL=$WsBaseUrl $FlutterArgs"
    } else {
        "call `"$FlutterCmd`" run -d `"$FlutterDevice`"$releaseFlag --dart-define=APP_ENV=$AppEnv --dart-define=API_BASE_URL=$ApiBaseUrl --dart-define=WS_BASE_URL=$WsBaseUrl $FlutterArgs"
    }
    $flutterCommand = "$flutterCommand 1> `"$FrontendLog`" 2> `"$FrontendErrLog`""
    Set-Content -LiteralPath $RunnerPath -Encoding Default -Value @("@echo off", "cd /d `"$FlutterDir`"", $flutterCommand, "exit /b %ERRORLEVEL%")
    return $true
}

function New-ReactRunner {
    param([string]$RunnerPath)
    $NpmCmd = Get-ExecutablePath -Configured (Get-EnvValue "NPM_CMD") -Candidates @("npm.cmd", "npm") -FallbackPath "" -Name "npm"
    $env:NPM_CMD = $NpmCmd
    Write-Log "Using npm: $NpmCmd"
    Assert-BatSafeArgs $ReactArgs "REACT_ARGS"
    $reactParts = Get-ReactDevUrlParts $ReactDevUrl
    Write-Log "React API base URL: $ReactApiBaseUrl"
    Write-Log "React WebSocket base URL: $ReactWsBaseUrl"
    Write-Log "React dev server: $($reactParts.Host):$($reactParts.Port)"
    $runDev = "call `"$NpmCmd`" run dev -- --host $($reactParts.Host) --port $($reactParts.Port) --strictPort $ReactArgs"
    if (-not (Test-Path -LiteralPath (Join-Path $ReactDir "node_modules"))) {
        Write-Log "React node_modules not found. Running npm install..."
        Set-Content -LiteralPath $RunnerPath -Encoding ASCII -Value @(
            "@echo off",
            "cd /d `"$ReactDir`"",
            "set `"VITE_API_BASE_URL=$ReactApiBaseUrl`"",
            "set `"VITE_WS_BASE_URL=$ReactWsBaseUrl`"",
            "call `"$NpmCmd`" install 1> `"$FrontendLog`" 2> `"$FrontendErrLog`"",
            "if errorlevel 1 exit /b %ERRORLEVEL%",
            ($runDev + " 1> `"$FrontendLog`" 2> `"$FrontendErrLog`""),
            "exit /b %ERRORLEVEL%"
        )
    } else {
        Set-Content -LiteralPath $RunnerPath -Encoding ASCII -Value @(
            "@echo off",
            "cd /d `"$ReactDir`"",
            "set `"VITE_API_BASE_URL=$ReactApiBaseUrl`"",
            "set `"VITE_WS_BASE_URL=$ReactWsBaseUrl`"",
            ($runDev + " 1> `"$FrontendLog`" 2> `"$FrontendErrLog`""),
            "exit /b %ERRORLEVEL%"
        )
    }
    return $true
}

function Invoke-LoginSmoke {
    if ($SmokeLogin -ine "true") { return }
    if ($BackendChoice -eq "none") { return }
    $base = "http://127.0.0.1:$script:BackendPort"
    $username = $SmokeLoginUsername
    $password = $SmokeLoginPassword
    if ($username -eq "admin" -and $password -eq "admin123") {
        $username = "smoke-$StartupRunId@local.test"
        $password = "pass12345"
        $registerUrl = "$base/api/auth/register"
        Write-Log "Registering login-smoke user $username..."
        $registerBody = @{ username = $username; password = $password; idempotencyKey = [guid]::NewGuid().ToString() } | ConvertTo-Json -Compress
        try {
            Invoke-RestMethod -Method Post -Uri $registerUrl -Body $registerBody -ContentType "application/json; charset=utf-8" -TimeoutSec 15 | Out-Null
        } catch {
            Write-Log "Register smoke returned $($_.Exception.Message); continuing to login in case the user already exists."
        }
    }
    $loginUrl = "$base/api/auth/login"
    Write-Log "Running login smoke against $loginUrl as $username..."
    $body = @{ username = $username; password = $password } | ConvertTo-Json -Compress
    try {
        $response = Invoke-RestMethod -Method Post -Uri $loginUrl -Body $body -ContentType "application/json; charset=utf-8" -TimeoutSec 15
        $token = $response.jwtToken
        if ([string]::IsNullOrWhiteSpace($token)) { $token = $response.accessToken }
        if ([string]::IsNullOrWhiteSpace([string]$token)) {
            Fail "Login smoke succeeded HTTP-wise but response had no jwtToken/accessToken."
        }
        Write-Log "Login smoke succeeded. Token fields present for $username."
    } catch {
        Fail "Login smoke failed against $loginUrl : $($_.Exception.Message)"
    }
}

# ---- main flow --------------------------------------------------------------

try {
    $redpandaPortNotice = Resolve-RedpandaKafkaHostPort
    $goBackendPortNotice = Resolve-GoBackendPort
    $reactPortNotice = Resolve-ReactDevPort
    $flutterPortNotice = Resolve-FlutterWebPort
    Update-FrontendRoutingDefaults
    Write-StartupSummary
    if (-not [string]::IsNullOrWhiteSpace($redpandaPortNotice)) {
        Write-Log $redpandaPortNotice
    }
    if (-not [string]::IsNullOrWhiteSpace($goBackendPortNotice)) {
        Write-Log $goBackendPortNotice
    }
    if (-not [string]::IsNullOrWhiteSpace($reactPortNotice)) {
        Write-Log $reactPortNotice
    }
    if (-not [string]::IsNullOrWhiteSpace($flutterPortNotice)) {
        Write-Log $flutterPortNotice
    }

    switch ($BackendChoice) {
        "spring" {
            if (-not (Test-Path -LiteralPath (Join-Path $SpringDir "pom.xml"))) { Fail "Spring Boot project not found: $SpringDir" }
            $backendReady = New-SpringRunner -RunnerPath $BackendRunner
            break
        }
        "go" {
            if (-not (Test-Path -LiteralPath (Join-Path $GoDir "go.mod"))) { Fail "Go project not found: $GoDir" }
            $backendReady = New-GoRunner -RunnerPath $BackendRunner
            break
        }
        "quarkus" {
            if (-not (Test-Path -LiteralPath (Join-Path $QuarkusDir "build.gradle"))) { Fail "Quarkus project not found: $QuarkusDir" }
            $backendReady = New-QuarkusRunner -RunnerPath $BackendRunner
            break
        }
        "cloud" {
            $backendReady = New-CloudRunner -RunnerPath $BackendRunner
            if (-not $backendReady) { Fail "Spring Cloud project not found: $CloudDir" }
            break
        }
        "none" { $backendReady = $false; break }
        default { Fail "Unsupported backend: $BackendChoice" }
    }

    if ($FrontendChoice -eq "flutter") {
        if (-not (Test-Path -LiteralPath (Join-Path $FlutterDir "pubspec.yaml"))) { Fail "Flutter project not found: $FlutterDir" }
        $frontendReady = New-FlutterRunner -RunnerPath $FrontendRunner -PubRunnerPath $FlutterPubRunner
    } elseif ($FrontendChoice -eq "react") {
        if (-not (Test-Path -LiteralPath (Join-Path $ReactDir "package.json"))) { Fail "React project not found: $ReactDir" }
        $frontendReady = New-ReactRunner -RunnerPath $FrontendRunner
    } else {
        $frontendReady = $false
    }

    if ($backendReady -or $frontendReady) {
        Clear-StaleProjectProcesses
    }

    if ($backendReady) {
        Assert-BackendPortsAvailable
    }

    if ($StartLocalServices -ieq "true" -and ($backendReady -or $frontendReady)) {
        Write-Log "Starting local Docker/Ollama environment..."
        & (Join-Path $ScriptDir "start-env.bat")
        if ($LASTEXITCODE -ne 0) { Fail "Local Docker/Ollama environment startup failed." }
    } else {
        Write-Log "Skipping local Docker/Ollama environment because START_LOCAL_SERVICES=false."
    }

    $healthUrl = Get-EffectiveBackendHealthUrl

    # Working directory for the runner process. The generated .bat runner does
    # `cd /d` into the right directory itself, but the process's initial working
    # directory should still match the selected app (for any relative resolution
    # before the `cd` takes effect).
    $backendWorkDir = switch ($BackendChoice) {
        "spring" { $SpringDir }
        "go" { $GoDir }
        "quarkus" { $QuarkusDir }
        "cloud" { $CloudDir }
        default { $RootDir }
    }
    $frontendWorkDir = if ($FrontendChoice -eq "react") { $ReactDir } else { $FlutterDir }

    if ($backendReady) {
        Write-Log "Starting backend ($BackendChoice)..."
        $script:BackendProcess = Start-RunnerProcess -RunnerPath $BackendRunner -WorkingDirectory $backendWorkDir
        Write-Log "Backend PID: $($script:BackendProcess.Id)"
        Write-Log "Backend stdout: $BackendLog"
        Write-Log "Backend stderr: $BackendErrLog"

        Write-Log "Waiting $BackendWaitSeconds seconds before backend health polling..."
        Start-Sleep -Seconds $BackendWaitSeconds
        Write-Log "Waiting up to $BackendHealthWaitSeconds seconds for $healthUrl..."
        $deadline = (Get-Date).AddSeconds($BackendHealthWaitSeconds)
        $healthy = $false
        while ((Get-Date) -lt $deadline) {
            if ($script:BackendProcess.HasExited) {
                Fail "Backend ($BackendChoice) exited before becoming healthy. Exit code: $($script:BackendProcess.ExitCode)"
            }
            if ((Invoke-HttpOk $healthUrl) -and (Test-BackendStartedByThisRun)) {
                Start-Sleep -Milliseconds 500
                if ($script:BackendProcess.HasExited) {
                    Fail "Backend ($BackendChoice) exited immediately after health check succeeded. Exit code: $($script:BackendProcess.ExitCode)"
                }
                Write-Log "Backend ($BackendChoice) is healthy."
                $healthy = $true
                break
            }
            Start-Sleep -Seconds 2
        }
        if (-not $healthy) {
            Fail "Backend ($BackendChoice) did not become healthy within $BackendHealthWaitSeconds seconds at $healthUrl."
        }
        Invoke-LoginSmoke
    }

    if ($frontendReady) {
        Write-Log "Browser URL: $BrowserUrl"
        if ($FrontendChoice -eq "flutter" -and $ClearStaleFlutterPort -ieq "true") {
            # Free the Flutter web port from any stale `flutter run` process
            # before starting, otherwise bind fails and Flutter exits immediately.
            # Runs for any flutter device (not just web-server): a leftover
            # web-server can still hold the port even when the new run targets
            # a different device.
            $fwPort = 3000
            $fwAddr = "127.0.0.1"
            if ($FlutterArgs -match "--web-port\s+(\d+)") { $fwPort = [int]$Matches[1] }
            if ($FlutterArgs -match "--web-hostname\s+(\S+)") { $fwAddr = $Matches[1].Trim('"') }
            Clear-StaleFlutterOnPort -Address $fwAddr -Port $fwPort
        }
        Write-Log "Starting frontend ($FrontendChoice)..."
        $script:FrontendProcess = Start-RunnerProcess -RunnerPath $FrontendRunner -WorkingDirectory $frontendWorkDir
        Write-Log "Frontend PID: $($script:FrontendProcess.Id)"
        Write-Log "Frontend stdout: $FrontendLog"
        Write-Log "Frontend stderr: $FrontendErrLog"
        Start-Sleep -Milliseconds 500
        if ($script:FrontendProcess.HasExited) {
            Fail "Frontend ($FrontendChoice) exited immediately after launch. Exit code: $($script:FrontendProcess.ExitCode)"
        }

        if ($FrontendChoice -eq "flutter" -and $FlutterDevice -ieq "web-server") {
            # First release compile is slow (no incremental module split like DDC),
            # so give it more time than the generic FRONTEND_WAIT_SECONDS budget.
            $flutterWaitSecs = $FrontendWaitSeconds
            if ($FlutterWebRelease -ieq "true") { $flutterWaitSecs = [Math]::Max($FrontendWaitSeconds, 600) }
            Write-Log "Waiting up to $flutterWaitSecs seconds for $FlutterWebUrl..."
            $flutterDeadline = (Get-Date).AddSeconds($flutterWaitSecs)
            $reachable = $false
            while ((Get-Date) -lt $flutterDeadline) {
                if ($script:FrontendProcess.HasExited) {
                    Fail "Frontend exited before the web server became reachable. Exit code: $($script:FrontendProcess.ExitCode)"
                }
                if (Invoke-HttpOk $FlutterWebUrl) {
                    Start-Sleep -Milliseconds 500
                    if ($script:FrontendProcess.HasExited) {
                        Fail "Frontend exited immediately after readiness check succeeded. Exit code: $($script:FrontendProcess.ExitCode)"
                    }
                    Write-Log "Flutter web server is reachable: $FlutterWebUrl"
                    $reachable = $true
                    break
                }
                Start-Sleep -Seconds 2
            }
            if (-not $reachable) {
                Fail "Flutter web server did not become reachable within $flutterWaitSecs seconds."
            }
            Open-FrontendInBrowser
        } elseif ($FrontendChoice -eq "react") {
            Write-Log "Waiting up to $FrontendWaitSeconds seconds for $ReactDevUrl..."
            $reactDeadline = (Get-Date).AddSeconds($FrontendWaitSeconds)
            $reachable = $false
            while ((Get-Date) -lt $reactDeadline) {
                if ($script:FrontendProcess.HasExited) {
                    Fail "Frontend exited before the dev server became reachable. Exit code: $($script:FrontendProcess.ExitCode)"
                }
                if (Invoke-HttpOk $ReactDevUrl) {
                    Start-Sleep -Milliseconds 500
                    if ($script:FrontendProcess.HasExited) {
                        Fail "Frontend exited immediately after readiness check succeeded. Exit code: $($script:FrontendProcess.ExitCode)"
                    }
                    Write-Log "React dev server is reachable: $ReactDevUrl"
                    $reachable = $true
                    break
                }
                Start-Sleep -Seconds 2
            }
            if (-not $reachable) {
                Fail "React dev server did not become reachable within $FrontendWaitSeconds seconds."
            }
            Open-FrontendInBrowser
        }
    }

    Write-Log "Startup flow completed. Press Ctrl-C to stop all started services. Logs are in $StartupLogDir"

    if ($backendReady -and $frontendReady) {
        while (-not $script:FrontendProcess.HasExited) {
            Start-Sleep -Seconds 1
            if ($script:BackendProcess.HasExited) {
                Fail "Backend ($BackendChoice) exited while frontend was still running. Exit code: $($script:BackendProcess.ExitCode)"
            }
        }
        $script:ExitCode = $script:FrontendProcess.ExitCode
    } elseif ($backendReady) {
        $script:BackendProcess.WaitForExit()
        $script:ExitCode = $script:BackendProcess.ExitCode
    } elseif ($frontendReady) {
        $script:FrontendProcess.WaitForExit()
        $script:ExitCode = $script:FrontendProcess.ExitCode
    }
} catch [System.Management.Automation.PipelineStoppedException] {
    Write-Log "Ctrl-C received. Stopping started services..."
    $script:ExitCode = 130
} catch {
    if ($script:ExitCode -eq 0) { $script:ExitCode = 1 }
    if (-not $script:FailureContextShown) {
        $message = $_.Exception.Message
        if ($_.InvocationInfo -and $_.InvocationInfo.PositionMessage) { $message = "$message`n$($_.InvocationInfo.PositionMessage)" }
        Write-Host ""
        Write-Host "[ERROR] $message"
        Add-Content -LiteralPath $StartupLog -Encoding ASCII -Value "[$StartupRunId $(Get-Date -Format HH:mm:ss.fff)] [ERROR] $message"
        Show-FailureContext
        $script:FailureContextShown = $true
    }
} finally {
    Cleanup
}

exit $script:ExitCode

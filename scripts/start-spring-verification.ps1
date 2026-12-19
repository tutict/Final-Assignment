param(
    [switch]$PrepareOnly,
    [string]$ProjectName = 'codex-spring-verify-secure'
)

$verificationRoot = Split-Path -Parent $PSScriptRoot
$verificationSecretDirectory = Join-Path $verificationRoot '.secrets/spring-verification'
$verificationSecretFile = Join-Path $verificationSecretDirectory 'mysql-root-password'
New-Item -ItemType Directory -Force -Path $verificationSecretDirectory | Out-Null
if (-not (Test-Path -LiteralPath $verificationSecretFile)) {
    $verificationBytes = New-Object byte[] 32
    $verificationRandom = [System.Security.Cryptography.RandomNumberGenerator]::Create()
    try {
        $verificationRandom.GetBytes($verificationBytes)
    } finally {
        $verificationRandom.Dispose()
    }
    [System.IO.File]::WriteAllText($verificationSecretFile,
        [Convert]::ToBase64String($verificationBytes), [System.Text.UTF8Encoding]::new($false))
}

$env:SPRING_VERIFY_SECRET_FILE = $verificationSecretFile
$env:TEST_DB_PASSWORD = [System.IO.File]::ReadAllText($verificationSecretFile)
$env:TEST_DB_USERNAME = 'root'
$env:TEST_DB_URL = 'jdbc:mysql://127.0.0.1:13316/traffic_test?useSSL=false&allowPublicKeyRetrieval=true&serverTimezone=Asia/Shanghai'
$env:TEST_ES_URI = 'http://127.0.0.1:19210'
$env:TEST_REDIS_PORT = '16379'
$env:TEST_KAFKA_SERVERS = '127.0.0.1:19092'
$env:SPRING_ELASTICSEARCH_URIS = $env:TEST_ES_URI

if (-not $PrepareOnly) {
    $verificationCompose = Join-Path $verificationRoot 'finalAssignmentBackend/src/test/resources/docker-validation/compose.yml'
    docker compose -p $ProjectName -f $verificationCompose up -d --wait --wait-timeout 180
    if ($LASTEXITCODE -ne 0) {
        throw 'Spring verification services did not become healthy. Existing volumes were preserved.'
    }
}
Write-Output 'Spring verification environment prepared; credentials remain in the ignored local secret file.'

param([switch]$RequireCredential)

$localMysqlRoot = Split-Path -Parent $PSScriptRoot
$localMysqlFile = $env:LOCAL_MYSQL_PASSWORD_FILE
if ([string]::IsNullOrWhiteSpace($localMysqlFile)) {
    $localMysqlFile = Join-Path $localMysqlRoot '.secrets/local-mysql/password'
}
$localMysqlUrl = $env:SPRING_DATASOURCE_URL
if ([string]::IsNullOrWhiteSpace($localMysqlUrl)) { $localMysqlUrl = $env:DB_URL }
if ([string]::IsNullOrWhiteSpace($localMysqlUrl)) { $localMysqlUrl = 'jdbc:mysql://127.0.0.1:3306/traffic' }
$localMysqlUser = $env:SPRING_DATASOURCE_USERNAME
if ([string]::IsNullOrWhiteSpace($localMysqlUser)) { $localMysqlUser = $env:DB_USERNAME }
if ([string]::IsNullOrWhiteSpace($localMysqlUser)) { $localMysqlUser = 'root' }
$localMysqlPassword = $env:SPRING_DATASOURCE_PASSWORD
if ([string]::IsNullOrWhiteSpace($localMysqlPassword)) { $localMysqlPassword = $env:DB_PASSWORD }

if ([string]::IsNullOrWhiteSpace($localMysqlPassword) -and (Test-Path -LiteralPath $localMysqlFile)) {
    if ($localMysqlUser -ceq 'root' -and $localMysqlUrl -match '^jdbc:mysql://(?:localhost|127\.0\.0\.1|\[::1\])(?::3306)?/') {
        $localMysqlPassword = [System.IO.File]::ReadAllText($localMysqlFile).TrimEnd("`r", "`n")
        if ([string]::IsNullOrWhiteSpace($localMysqlPassword)) { throw 'Local MySQL credential file is empty.' }
    }
}
if ([string]::IsNullOrWhiteSpace($localMysqlPassword)) {
    if ($RequireCredential) { throw 'Set DB_PASSWORD or SPRING_DATASOURCE_PASSWORD, or provide LOCAL_MYSQL_PASSWORD_FILE for local root on port 3306.' }
    return
}
foreach ($localMysqlVariable in @('DB_PASSWORD','SPRING_DATASOURCE_PASSWORD','AUTH_DB_PASSWORD','RAG_DB_PASSWORD','QUARKUS_DATASOURCE_PASSWORD')) {
    if ([string]::IsNullOrWhiteSpace([Environment]::GetEnvironmentVariable($localMysqlVariable, 'Process'))) {
        [Environment]::SetEnvironmentVariable($localMysqlVariable, $localMysqlPassword, 'Process')
    }
}

<# 任务 154：在已迁移的隔离 MySQL 8 验证库运行容量与读性能用例。 #>
[CmdletBinding()]
param(
    [ValidatePattern('^[A-Za-z0-9_]+_acceptance$')]
    [string]$Database = 'thesis_chamber_acceptance',
    [switch]$IncludeAlerts,
    [ValidateRange(1, 65535)]
    [int]$AppPort = 8081
)

$ErrorActionPreference = 'Stop'
$projectRoot = Split-Path -Parent (Split-Path -Parent $MyInvocation.MyCommand.Path)
$envFile = Join-Path $projectRoot '.env'
if (-not (Test-Path -LiteralPath $envFile)) { throw 'Missing .env for MySQL credentials.' }
$config = @{}
foreach ($line in Get-Content -LiteralPath $envFile) {
    $trimmed = $line.Trim()
    if (-not $trimmed -or $trimmed.StartsWith('#') -or -not $trimmed.Contains('=')) { continue }
    $parts = $trimmed.Split('=', 2)
    $config[$parts[0].Trim()] = $parts[1].Trim()
}
$port = if ($config['MYSQL_PORT']) { $config['MYSQL_PORT'] } else { '3306' }
if ($port -notmatch '^\d{1,5}$') { throw 'Invalid MYSQL_PORT.' }
$username = if ($config['MYSQL_USERNAME']) { $config['MYSQL_USERNAME'] } else { 'root' }
$password = if ($config['MYSQL_PASSWORD']) { $config['MYSQL_PASSWORD'] } else { $config['MYSQL_ROOT_PASSWORD'] }
if (-not $password) { throw 'Missing MySQL password in .env.' }

$env:PRELAUNCH_MYSQL_JDBC_URL = "jdbc:mysql://127.0.0.1:$port/$Database" +
    '?useUnicode=true&serverTimezone=Asia/Shanghai&useSSL=false&allowPublicKeyRetrieval=true&rewriteBatchedStatements=true'
$env:PRELAUNCH_MYSQL_USERNAME = $username
$env:PRELAUNCH_MYSQL_PASSWORD = $password
if ($IncludeAlerts) {
    $env:PRELAUNCH_DEPLOYED_APP_URL = "http://127.0.0.1:$AppPort/api/v1"
}
$logFile = Join-Path $projectRoot 'prelaunch-acceptance\mysql-capacity-run.log'
$testSelection = 'PreLaunchAcceptanceIntegrationTest#task154_capacityAndReadPerformanceStayWithinBudgets'
if ($IncludeAlerts) { $testSelection += '+task157_deployedApplicationReadsSyntheticAlert' }
$mavenArgs = @(
    '-s', '.mvn-local-settings.xml', '-pl', 'app', '-am', 'test',
    "-Dtest=$testSelection",
    '-Dsurefire.failIfNoSpecifiedTests=false'
)
Push-Location $projectRoot
try {
    $ErrorActionPreference = 'Continue'
    & mvn @mavenArgs 2>&1 | Tee-Object -FilePath $logFile
    if ($LASTEXITCODE -ne 0) { throw "MySQL capacity acceptance failed; see $logFile" }
} finally {
    Pop-Location
    Remove-Item Env:PRELAUNCH_MYSQL_JDBC_URL, Env:PRELAUNCH_MYSQL_USERNAME, Env:PRELAUNCH_MYSQL_PASSWORD, Env:PRELAUNCH_DEPLOYED_APP_URL -ErrorAction SilentlyContinue
}

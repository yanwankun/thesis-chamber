<#
上线前验收任务 157：单机部署、迁移、备份与恢复。
用法：
  powershell -ExecutionPolicy Bypass -File scripts/prelaunch-deploy.ps1 -Mode Prepare
  powershell -ExecutionPolicy Bypass -File scripts/prelaunch-deploy.ps1 -Mode Backup
  powershell -ExecutionPolicy Bypass -File scripts/prelaunch-deploy.ps1 -Mode Restore -Database thesis_chamber_acceptance -BackupFile <sql> -AllowDataLoss
  powershell -ExecutionPolicy Bypass -File scripts/prelaunch-deploy.ps1 -Mode Full -Database thesis_chamber_acceptance -AllowDataLoss

Restore/Full 会重建 MySQL 数据库，必须显式传 -Database 和 -AllowDataLoss，且仅接受 *_acceptance 库名。
#>
[CmdletBinding()]
param(
    [ValidateSet('Prepare', 'Backup', 'Restore', 'Verify', 'Full')]
    [string]$Mode = 'Full',
    [string]$ProjectRoot = '',
    [string]$MysqlContainer = 'thesis-chamber-mysql',
    [ValidatePattern('^[A-Za-z0-9_]+$')]
    [string]$Database = 'thesis_chamber',
    [string]$BackupDir = '',
    [string]$BackupFile,
    [int]$AppPort = 8080,
    [string]$AdminToken,
    [switch]$AllowDataLoss
)

$ErrorActionPreference = 'Stop'
if ([string]::IsNullOrWhiteSpace($ProjectRoot)) {
    $ProjectRoot = Split-Path -Parent (Split-Path -Parent $MyInvocation.MyCommand.Path)
}
if ($Mode -in @('Restore', 'Full') -and -not $AllowDataLoss) {
    throw "$Mode recreates the database. Pass -AllowDataLoss only for an isolated validation database."
}
if ($Mode -in @('Restore', 'Full') -and -not $PSBoundParameters.ContainsKey('Database')) {
    throw "$Mode requires an explicit -Database to identify the database that will be recreated."
}
if ($Mode -in @('Restore', 'Full') -and $Database -notmatch '_acceptance$') {
    throw "$Mode requires an isolated database name ending in _acceptance."
}
if ([string]::IsNullOrWhiteSpace($BackupDir)) { $BackupDir = Join-Path $ProjectRoot 'prelaunch-acceptance\backups' }
$prelaunchDir = Join-Path $ProjectRoot 'prelaunch-acceptance'
$appLog = Join-Path $prelaunchDir 'app.out.log'
$appErrorLog = Join-Path $prelaunchDir 'app.err.log'
$pidFile = Join-Path $prelaunchDir 'app.pid'
$recordFile = Join-Path $prelaunchDir 'deployment-record.md'
New-Item -ItemType Directory -Force -Path $prelaunchDir, $BackupDir | Out-Null

function Write-Record([string[]]$Lines) {
    $header = @(
        '## 上线前部署验收记录',
        '',
        "- 时间：$([DateTime]::Now.ToString('yyyy-MM-dd HH:mm:sszzz'))",
        "- 模式：$Mode",
        "- 项目：$ProjectRoot",
        "- MySQL 容器：$MysqlContainer / 数据库：$Database",
        "- 应用端口：$AppPort",
        ''
    )
    [IO.File]::WriteAllText($recordFile, ($header + $Lines + '') -join [Environment]::NewLine,
        [Text.UTF8Encoding]::new($false))
}

function Read-DotEnv([string]$Path) {
    $values = @{}
    if (-not (Test-Path -LiteralPath $Path)) { return $values }
    foreach ($line in Get-Content -LiteralPath $Path) {
        $trimmed = $line.Trim()
        if (-not $trimmed -or $trimmed.StartsWith('#') -or $trimmed -notmatch '^[^=]+=.+$') { continue }
        $parts = $trimmed.Split('=', 2)
        $values[$parts[0].Trim()] = $parts[1].Trim()
    }
    return $values
}

function Wait-MySqlHealthy([int]$TimeoutSeconds = 120) {
    $deadline = [DateTime]::UtcNow.AddSeconds($TimeoutSeconds)
    while ([DateTime]::UtcNow -lt $deadline) {
        $status = docker inspect --format '{{.State.Health.Status}}' $MysqlContainer 2>$null
        if ($status -eq 'healthy') { return $true }
        Start-Sleep -Seconds 3
    }
    throw "MySQL container did not become healthy in $TimeoutSeconds seconds."
}

function Wait-RedisHealthy([int]$TimeoutSeconds = 120) {
    $deadline = [DateTime]::UtcNow.AddSeconds($TimeoutSeconds)
    while ([DateTime]::UtcNow -lt $deadline) {
        $status = docker inspect --format '{{.State.Health.Status}}' $redisContainer 2>$null
        if ($status -eq 'healthy') { return $true }
        Start-Sleep -Seconds 3
    }
    throw "Redis container did not respond PONG in $TimeoutSeconds seconds."
}

function Stop-ManagedApp {
    if (-not (Test-Path -LiteralPath $pidFile)) { return }
    $savedPid = Get-Content -LiteralPath $pidFile -ErrorAction SilentlyContinue | Select-Object -First 1
    if ($savedPid -match '^\d+$') {
        $process = Get-Process -Id ([int]$savedPid) -ErrorAction SilentlyContinue
        if ($process -and $process.ProcessName -eq 'java') {
            Stop-Process -Id $process.Id -Force
            Wait-Process -Id $process.Id -Timeout 30 -ErrorAction SilentlyContinue
        }
    }
    Remove-Item -LiteralPath $pidFile -Force -ErrorAction SilentlyContinue
}

function Start-ManagedApp {
    Stop-ManagedApp
    $envMap = Read-DotEnv (Join-Path $ProjectRoot '.env')
    $env:MYSQL_HOST = '127.0.0.1'
    $env:MYSQL_PORT = if ($envMap.ContainsKey('MYSQL_PORT')) { $envMap['MYSQL_PORT'] } else { '3306' }
    $env:MYSQL_DATABASE = $Database
    $env:MYSQL_USERNAME = if ($envMap.ContainsKey('MYSQL_USERNAME')) { $envMap['MYSQL_USERNAME'] } else { 'root' }
    $env:MYSQL_PASSWORD = if ($envMap.ContainsKey('MYSQL_PASSWORD')) { $envMap['MYSQL_PASSWORD'] } else { $envMap['MYSQL_ROOT_PASSWORD'] }
    $env:REDIS_HOST = '127.0.0.1'
    $env:REDIS_PORT = if ($envMap.ContainsKey('REDIS_PORT')) { $envMap['REDIS_PORT'] } else { '6379' }
    if ($envMap.ContainsKey('REDIS_PASSWORD')) { $env:REDIS_PASSWORD = $envMap['REDIS_PASSWORD'] }
    if (-not $envMap.ContainsKey('JWT_SECRET') -or [string]::IsNullOrWhiteSpace($envMap['JWT_SECRET'])) {
        throw 'JWT_SECRET is required when starting the prod profile.'
    }
    $env:JWT_SECRET = $envMap['JWT_SECRET']
    if ($envMap.ContainsKey('JWT_EXPIRATION_SECONDS')) {
        $env:JWT_EXPIRATION_SECONDS = $envMap['JWT_EXPIRATION_SECONDS']
    }
    $env:SPRING_PROFILES_ACTIVE = 'prod'
    $env:SERVER_PORT = [string]$AppPort
    foreach ($key in $envMap.Keys) {
        if ($key -like 'MARKET_*' -or $key -like 'FX_*') {
            [Environment]::SetEnvironmentVariable($key, $envMap[$key], 'Process')
        }
    }

    $jar = Get-ChildItem -LiteralPath (Join-Path $ProjectRoot 'thesis-chamber-web\target') -Filter '*.jar' |
        Where-Object { $_.Name -notlike '*sources*' } |
        Sort-Object LastWriteTime -Descending | Select-Object -First 1
    if (-not $jar) { throw 'No application jar found. Run Prepare first.' }

    $process = Start-Process -FilePath 'java' -ArgumentList @('-jar', $jar.FullName) `
        -WorkingDirectory $ProjectRoot -RedirectStandardOutput $appLog -RedirectStandardError $appErrorLog `
        -PassThru -WindowStyle Hidden
    Set-Content -LiteralPath $pidFile -Value $process.Id -Encoding ASCII

    $deadline = [DateTime]::UtcNow.AddSeconds(90)
    $healthUrl = "http://127.0.0.1:$AppPort/api/v1/actuator/health"
    while ([DateTime]::UtcNow -lt $deadline) {
        try {
            $health = Invoke-RestMethod -Uri $healthUrl -Method Get -TimeoutSec 3
            if ($health.status -eq 'UP') { return $health }
        } catch {
            Start-Sleep -Seconds 3
        }
    }
    Stop-ManagedApp
    throw "Application health check failed: $healthUrl"
}

function Test-Prerequisites {
    foreach ($command in 'docker', 'mvn', 'java') {
        if (-not (Get-Command $command -ErrorAction SilentlyContinue)) {
            throw "Required command not found: $command"
        }
    }
    docker info *> $null
    if ($LASTEXITCODE -ne 0) { throw 'Docker daemon is unavailable.' }
}

function Invoke-MySqlScript([string]$Sql, [switch]$NoDatabase) {
    $localFile = Join-Path $prelaunchDir ('mysql-' + [guid]::NewGuid().ToString('N') + '.sql')
    $containerFile = '/tmp/prelaunch-' + [guid]::NewGuid().ToString('N') + '.sql'
    try {
        [IO.File]::WriteAllText($localFile, $Sql + [Environment]::NewLine,
            [Text.UTF8Encoding]::new($false))
        docker cp $localFile "$($MysqlContainer):$containerFile" | Out-Null
        if ($LASTEXITCODE -ne 0) { throw 'Could not copy SQL into MySQL container.' }
        if ($NoDatabase) {
            $result = docker exec $MysqlContainer sh -c 'MYSQL_PWD="$MYSQL_ROOT_PASSWORD" exec mysql -uroot -N -B < "$1"' sh $containerFile
        } else {
            $result = docker exec $MysqlContainer sh -c 'MYSQL_PWD="$MYSQL_ROOT_PASSWORD" exec mysql -uroot -N -B -D "$1" < "$2"' sh $Database $containerFile
        }
        if ($LASTEXITCODE -ne 0) { throw 'MySQL SQL execution failed.' }
        return $result
    } finally {
        docker exec $MysqlContainer rm -f $containerFile | Out-Null
        Remove-Item -LiteralPath $localFile -Force -ErrorAction SilentlyContinue
    }
}

function Invoke-Prepare {
    Test-Prerequisites
    Stop-ManagedApp
    Push-Location $ProjectRoot
    try {
        mvn -s .mvn-local-settings.xml -pl thesis-chamber-web -am package "-DskipTests"
        if ($LASTEXITCODE -ne 0) { throw 'Maven package failed.' }
        docker compose up -d mysql redis
        if ($LASTEXITCODE -ne 0) { throw 'docker compose up failed.' }
        Wait-MySqlHealthy
        Wait-RedisHealthy
        $databaseSql = if ($Mode -eq 'Full') {
            'DROP DATABASE IF EXISTS ' + $Database + '; CREATE DATABASE ' + $Database +
                ' CHARACTER SET utf8mb4 COLLATE utf8mb4_unicode_ci'
        } else {
            'CREATE DATABASE IF NOT EXISTS ' + $Database + ' CHARACTER SET utf8mb4 COLLATE utf8mb4_unicode_ci'
        }
        Invoke-MySqlScript $databaseSql -NoDatabase | Out-Null
        Start-ManagedApp | Out-Null
    } finally {
        Pop-Location
    }
}

function Invoke-Verify([string[]]$Notes = @()) {
    $healthUrl = "http://127.0.0.1:$AppPort/api/v1/actuator/health"
    $health = Invoke-RestMethod -Uri $healthUrl -Method Get -TimeoutSec 5
    if ($health.status -ne 'UP') { throw "Application is not UP: $($health.status)" }

    $migrationOutput = Invoke-MySqlScript 'SELECT version, success FROM flyway_schema_history ORDER BY installed_rank'
    $migrationRows = @($migrationOutput | Where-Object { $_ -match '^\d+\s+[01]$' })
    if ($migrationRows.Count -lt 5) { throw "Expected at least 5 Flyway rows, got $($migrationRows.Count)." }
    if (($migrationRows | Where-Object { $_ -notmatch '^\d+\s+1$' }).Count -gt 0) {
        throw 'Flyway history contains a failed migration.'
    }

    $alertResult = '待独立验收：使用 run-prelaunch-mysql-capacity.ps1 -IncludeAlerts'
    if ($AdminToken) {
        $alerts = Invoke-RestMethod -Uri "http://127.0.0.1:$AppPort/api/v1/admin/alerts?pageNo=1&pageSize=20" `
            -Headers @{ Authorization = "Bearer $AdminToken" } -Method Get -TimeoutSec 5
        $alertResult = "HTTP OK，items=$(@($alerts.data.items).Count)"
    }

    $logText = ''
    if (Test-Path -LiteralPath $appLog) { $logText = Get-Content -LiteralPath $appLog -Raw }
    $errorCount = [regex]::Matches($logText, '\bERROR\b').Count
    $lines = @(
        "### 验证结果",
        "- Actuator health：UP",
        "- Flyway：$($migrationRows.Count) 个版本全部 success=1",
        "- 告警入口：$alertResult",
        "- 应用日志：$appLog（ERROR 计数 $errorCount）",
        "- 错误日志：$appErrorLog"
    ) + $Notes
    Write-Record $lines
    Write-Output ($lines -join [Environment]::NewLine)
}

function Get-DatabaseCounts {
    $tables = @(
        'flyway_schema_history', 'sys_user', 'sys_system_config', 'sys_audit_log',
        'sys_asset_class', 'mkt_market', 'mkt_instrument', 'ast_asset',
        'ast_cash_account', 'mkt_fx_currency', 'mkt_fx_rate', 'ast_trade',
        'ast_cash_flow', 'ast_ledger_baseline', 'ast_trade_revision', 'ast_ledger_batch',
        'mkt_price_snapshot', 'val_valuation_snapshot', 'val_holding_snapshot',
        'val_reconciliation_log', 'mkt_kline', 'mkt_provider_health',
        'usr_favorite_list', 'usr_favorite_item', 'usr_watch_item'
    )
    $parts = @($tables | ForEach-Object { '(SELECT COUNT(*) FROM ' + $_ + ')' })
    $query = 'SELECT CONCAT_WS(''|'', ' + ($parts -join ', ') + ')'
    $result = @(Invoke-MySqlScript $query)
    if ($result.Count -ne 1) {
        throw 'Database row count query failed.'
    }
    return [string]$result
}

function Invoke-SeedRestoreProbe {
    $query = "INSERT INTO sys_user (username, password_hash, role, status) " +
        "VALUES ('prelaunch_restore_probe', 'invalid-test-hash', 'USER', 'PENDING'); " +
        "INSERT INTO ast_cash_account " +
        "(user_id, currency, account_name, balance, opening_balance, opened_at, adjustment, status) " +
        "SELECT id, 'CNY', 'restore-probe', 12.34, 12.34, CURRENT_TIMESTAMP, 0, 'ACTIVE' " +
        "FROM sys_user WHERE username = 'prelaunch_restore_probe'"
    Invoke-MySqlScript $query | Out-Null
}

function Assert-RestoreProbe {
    $query = "SELECT COUNT(*) FROM ast_cash_account a JOIN sys_user u ON u.id = a.user_id " +
        "WHERE u.username = 'prelaunch_restore_probe' AND a.account_name = 'restore-probe' " +
        "AND a.balance = 12.34"
    $count = Invoke-MySqlScript $query
    if ([string]$count -ne '1') {
        throw "Restore probe differs after recovery: $count"
    }
}

function Invoke-Backup {
    if (-not (docker ps --format '{{.Names}}' | Where-Object { $_ -eq $MysqlContainer })) {
        throw "MySQL container is not running: $MysqlContainer"
    }
    $stamp = Get-Date -Format 'yyyyMMdd-HHmmss'
    $target = Join-Path $BackupDir "thesis-chamber-$stamp.sql"
    $containerFile = '/tmp/prelaunch-' + [guid]::NewGuid().ToString('N') + '.sql'
    $dumpCommand = 'MYSQL_PWD="$MYSQL_ROOT_PASSWORD" exec mysqldump -uroot --single-transaction --routines --triggers "$1" > "$2"'
    try {
        docker exec $MysqlContainer sh -c $dumpCommand sh $Database $containerFile
        if ($LASTEXITCODE -ne 0) { throw 'mysqldump failed.' }
        docker cp "${MysqlContainer}:$containerFile" $target | Out-Null
        if ($LASTEXITCODE -ne 0) { throw 'docker cp backup failed.' }
    } finally {
        docker exec $MysqlContainer rm -f $containerFile | Out-Null
    }
    if (-not (Test-Path -LiteralPath $target) -or (Get-Item -LiteralPath $target).Length -eq 0) {
        throw "Backup file was not created: $target"
    }
    Write-Record @("### 备份结果", "- SQL：$target", "- 大小：$((Get-Item -LiteralPath $target).Length) bytes")
    return $target
}

function Invoke-Restore([string]$File) {
    if (-not $AllowDataLoss) {
        throw 'Restore recreates the database. Re-run with -AllowDataLoss after confirming the backup.'
    }
    if (-not $File -or -not (Test-Path -LiteralPath $File)) { throw "Backup file not found: $File" }
    $File = (Resolve-Path -LiteralPath $File).Path
    if ((Get-Item -LiteralPath $File).Length -eq 0) { throw "Backup file is empty: $File" }
    Stop-ManagedApp
    $containerFile = '/tmp/prelaunch-' + [guid]::NewGuid().ToString('N') + '.sql'
    try {
        docker cp $File "${MysqlContainer}:$containerFile" | Out-Null
        if ($LASTEXITCODE -ne 0) { throw 'docker cp restore file failed.' }
        Invoke-MySqlScript ('DROP DATABASE IF EXISTS ' + $Database + '; CREATE DATABASE ' + $Database +
            ' CHARACTER SET utf8mb4 COLLATE utf8mb4_unicode_ci') -NoDatabase | Out-Null
        $restoreCommand = 'MYSQL_PWD="$MYSQL_ROOT_PASSWORD" exec mysql -uroot -D "$1" < "$2"'
        docker exec $MysqlContainer sh -c $restoreCommand sh $Database $containerFile
        if ($LASTEXITCODE -ne 0) { throw 'Backup restore failed.' }
    } finally {
        docker exec $MysqlContainer rm -f $containerFile | Out-Null
    }
    Start-ManagedApp | Out-Null
    Write-Record @("### 恢复结果", "- 恢复文件：$File", "- 应用已重启并通过健康检查")
}

$redisContainer = 'thesis-chamber-redis'
switch ($Mode) {
    'Prepare' { Invoke-Prepare; Invoke-Verify @('- 操作：构建、启动 MySQL/Redis、空库迁移、启动应用') }
    'Backup' { $created = Invoke-Backup; Write-Output "Backup created: $created" }
    'Restore' { Invoke-Restore $BackupFile; Invoke-Verify @('- 操作：停应用、重建库、恢复 SQL、重启应用') }
    'Verify' { Invoke-Verify }
    'Full' {
        Invoke-Prepare
        Invoke-SeedRestoreProbe
        Invoke-Verify @('- 操作：全流程部署验证')
        $beforeCounts = Get-DatabaseCounts
        $created = Invoke-Backup
        Invoke-Restore $created
        $afterCounts = Get-DatabaseCounts
        if ($beforeCounts -ne $afterCounts) {
            throw "Restored row counts differ: before=$beforeCounts after=$afterCounts"
        }
        Assert-RestoreProbe
        Invoke-Verify @("- 操作：全流程备份恢复验证；备份文件 $created",
            "- 恢复前后 24 张业务表及 Flyway 行数一致：$afterCounts",
            '- 验收用户与 12.34 CNY 现金账户恢复一致')
        Write-Output 'Run scripts/run-prelaunch-mysql-capacity.ps1 -IncludeAlerts to check the authenticated alert API.'
    }
}

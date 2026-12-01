<#
执行上线前验收门禁：文档/路由同步、后端回归、前端契约、前端构建。
加 -IncludeDeployment 时只做运行中服务的健康/迁移/告警检查；部署/备份/恢复用 prelaunch-deploy.ps1。
#>
[CmdletBinding()]
param(
    [string]$ProjectRoot = '',
    [switch]$IncludeDeployment,
    [string]$ValidationDatabase = 'thesis_chamber_acceptance'
)

$ErrorActionPreference = 'Stop'
if ([string]::IsNullOrWhiteSpace($ProjectRoot)) {
    $ProjectRoot = Split-Path -Parent $MyInvocation.MyCommand.Path
    $ProjectRoot = Split-Path -Parent $ProjectRoot
}

function Invoke-Gate([string]$Name, [scriptblock]$Action) {
    Write-Host "==> $Name" -ForegroundColor Cyan
    & $Action
    if ($LASTEXITCODE -ne 0) { throw "$Name failed with exit code $LASTEXITCODE" }
    Write-Host "[PASS] $Name" -ForegroundColor Green
}

Push-Location $ProjectRoot
try {
    Invoke-Gate '150 route/table sync audit' { node _audit_sync.js }
    Invoke-Gate '151-153 regression and H2 capacity smoke' {
        mvn -s .mvn-local-settings.xml -q test
    }
    Invoke-Gate '155/156 static web contract check' {
        node prelaunch-acceptance/web-contract-check.mjs
    }
    Invoke-Gate 'web production build' {
        Push-Location (Join-Path $ProjectRoot 'web')
        try {
            npm run build
        } finally {
            Pop-Location
        }
    }
    if ($IncludeDeployment) {
        Invoke-Gate '157 running deployment verification' {
            powershell -NoProfile -ExecutionPolicy Bypass -File scripts/prelaunch-deploy.ps1 `
                -Mode Verify -Database $ValidationDatabase
        }
    } else {
        Write-Host '[SKIP] 157 deployment verification (Docker/MySQL validation environment not requested)' -ForegroundColor Yellow
    }
    Write-Host 'AUTOMATED PRE-LAUNCH GATE PASSED; manual and MySQL gates are recorded separately' -ForegroundColor Green
} finally {
    Pop-Location
}

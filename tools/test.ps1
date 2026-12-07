param(
    [switch]$Integration,
    [switch]$Offline,
    [string]$MavenRepository
)

$ErrorActionPreference = 'Stop'
$projectRoot = Split-Path -Parent $PSScriptRoot
$backendPath = Join-Path $projectRoot 'backend'
$frontPath = Join-Path $projectRoot 'front'
$workspaceCache = Join-Path $backendPath '.cache\maven-repository'
if (-not $MavenRepository -and (Test-Path -LiteralPath $workspaceCache)) {
    $MavenRepository = $workspaceCache
}

$mavenArgs = @('-B')
if ($Offline) { $mavenArgs += '-o' }
if ($MavenRepository) { $mavenArgs += "-Dmaven.repo.local=$MavenRepository" }
if ($Integration) { $mavenArgs += '-Diot.integration=true' }
$mavenArgs += 'package'

Push-Location $backendPath
try {
    & mvn @mavenArgs
    if ($LASTEXITCODE -ne 0) { throw 'Backend tests or package failed' }
} finally { Pop-Location }

Push-Location $frontPath
try {
    & node --test (Join-Path $projectRoot 'tools/local-config.test.mjs') (Join-Path $projectRoot 'tools/video-setup.test.mjs') (Join-Path $projectRoot 'tools/telemetry-migration.test.mjs')
    if ($LASTEXITCODE -ne 0) { throw 'Local runner isolation tests failed' }
    & npm.cmd test
    if ($LASTEXITCODE -ne 0) { throw 'Frontend tests failed' }
    & npm.cmd run build
    if ($LASTEXITCODE -ne 0) { throw 'Frontend build failed' }
} finally { Pop-Location }

Push-Location (Join-Path $projectRoot 'app')
try {
    & npm.cmd test
    if ($LASTEXITCODE -ne 0) { throw 'Mobile app tests failed' }
    & npm.cmd run build
    if ($LASTEXITCODE -ne 0) { throw 'Mobile app build failed' }
} finally { Pop-Location }

Write-Output 'EasyIoT tests and builds passed.'

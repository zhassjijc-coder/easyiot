param(
    [switch]$SkipBuild,
    [Alias('OutputDir')][string]$OutputDirectory,
    [string]$ReleaseId = (Get-Date).ToUniversalTime().ToString('yyyyMMdd-HHmmss'),
    [string]$MavenRepository,
    [switch]$Offline,
    [switch]$Help
)

$ErrorActionPreference = 'Stop'
if ($Help) {
    Write-Output @'
Usage: powershell -File tools/package-release.ps1 [-SkipBuild] [-OutputDirectory PATH]
       [-ReleaseId ID] [-MavenRepository PATH] [-Offline] [-Help]
Default: backend unit tests + package, npm ci, frontend tests + build, then package.
-SkipBuild packages existing artifacts WITHOUT rerunning tests/builds; their freshness is your responsibility.
-Offline applies to Maven only; npm ci still requires its configured registry/cache.
Requires tar; normal builds also need JDK 17, Maven and Node.js 22.12+ with npm.
Output: deploy/.cache/releases/easyiot-ID/ and easyiot-ID.tar.gz, with SHA256 checksums.
The bundle contains no real .env, database, MQTT data, node_modules or application source tree.
'@
    exit 0
}

$projectRoot = Split-Path -Parent $PSScriptRoot
if (-not $OutputDirectory) { $OutputDirectory = Join-Path $projectRoot 'deploy/.cache/releases' }
$outputPath = [IO.Path]::GetFullPath($OutputDirectory)
$frontPath = Join-Path $projectRoot 'front/dist'
$jarPath = Join-Path $projectRoot 'backend/target/easy-iot-backend-1.0.0.jar'
if ($ReleaseId -notmatch '^[A-Za-z0-9][A-Za-z0-9._-]{0,63}$') { throw 'ReleaseId must be 1-64 letters, numbers, dots, underscores or hyphens, starting with a letter/number.' }
if ($outputPath.TrimEnd('\', '/') -eq $frontPath.TrimEnd('\', '/') -or $outputPath.StartsWith($frontPath + [IO.Path]::DirectorySeparatorChar, [StringComparison]::OrdinalIgnoreCase)) { throw 'OutputDirectory must be outside front/dist.' }
$packageName = "easyiot-$ReleaseId"
$packagePath = Join-Path $outputPath $packageName
$archivePath = Join-Path $outputPath "$packageName.tar.gz"
foreach ($destination in @($packagePath, $archivePath, "$archivePath.sha256")) {
    if (Test-Path -LiteralPath $destination) { throw "Refusing to overwrite: $destination" }
}
if (-not (Get-Command tar -ErrorAction SilentlyContinue)) { throw 'tar is required (included in current Windows; use tar.exe or bsdtar).' }

function Invoke-Checked([string]$Program, [string[]]$Arguments) {
    & $Program @Arguments
    if ($LASTEXITCODE -ne 0) { throw "$Program failed (exit $LASTEXITCODE). No release was published." }
}

if (-not $SkipBuild) {
    foreach ($commandName in @('java', 'mvn', 'node', 'npm')) {
        if (-not (Get-Command $commandName -ErrorAction SilentlyContinue)) { throw "Missing dependency: $commandName" }
    }
    $nodeVersion = & node --version
    if ($LASTEXITCODE -ne 0 -or $nodeVersion -notmatch '^v(\d+)\.(\d+)\.' -or [int]$Matches[1] -lt 22 -or ([int]$Matches[1] -eq 22 -and [int]$Matches[2] -lt 12)) { throw 'Node.js 22.12+ required' }
    Invoke-Checked 'node' @('--test', (Join-Path $projectRoot 'tools/local-config.test.mjs'), (Join-Path $projectRoot 'tools/video-setup.test.mjs'), (Join-Path $projectRoot 'tools/telemetry-migration.test.mjs'))
    if (-not $MavenRepository -and (Test-Path -LiteralPath (Join-Path $projectRoot 'backend/.cache/maven-repository'))) { $MavenRepository = Join-Path $projectRoot 'backend/.cache/maven-repository' }
    $mavenArgs = @('-B')
    if ($Offline) { $mavenArgs += '-o' }
    if ($MavenRepository) { $mavenArgs += "-Dmaven.repo.local=$([IO.Path]::GetFullPath($MavenRepository))" }
    $mavenArgs += 'package'
    Push-Location (Join-Path $projectRoot 'backend')
    try { Invoke-Checked 'mvn' $mavenArgs } finally { Pop-Location }
    Push-Location (Join-Path $projectRoot 'front')
    try {
        $npmCommand = if ($env:OS -eq 'Windows_NT') { 'npm.cmd' } else { 'npm' }
        Invoke-Checked $npmCommand @('ci')
        Invoke-Checked $npmCommand @('test')
        Invoke-Checked $npmCommand @('run', 'build')
    } finally { Pop-Location }
    Push-Location (Join-Path $projectRoot 'app')
    try {
        Invoke-Checked $npmCommand @('ci')
        Invoke-Checked $npmCommand @('test')
        Invoke-Checked $npmCommand @('run', 'build')
    } finally { Pop-Location }
} else { Write-Warning 'SkipBuild: packaging existing files. Tests, build and source freshness were NOT verified by this run.' }

if (-not (Test-Path -LiteralPath $jarPath -PathType Leaf) -or (Get-Item -LiteralPath $jarPath).Length -eq 0) { throw "Missing application JAR: $jarPath" }
Add-Type -AssemblyName System.IO.Compression.FileSystem
$jar = [IO.Compression.ZipFile]::OpenRead($jarPath)
try {
    foreach ($entry in @('META-INF/MANIFEST.MF', 'BOOT-INF/classes/com/easyiot/EasyIotApplication.class', 'org/springframework/boot/loader/launch/JarLauncher.class')) {
        if (-not $jar.GetEntry($entry)) { throw "Not a runnable EasyIoT Spring Boot JAR (missing $entry)." }
    }
} finally { $jar.Dispose() }
if (-not (Test-Path -LiteralPath (Join-Path $frontPath 'index.html') -PathType Leaf)) { throw 'Missing front/dist/index.html. Build the frontend first.' }
$frontFiles = @(Get-ChildItem -LiteralPath $frontPath -Recurse -Force)
foreach ($item in @((Get-Item -LiteralPath $frontPath)) + $frontFiles) {
    if ($item.Attributes -band [IO.FileAttributes]::ReparsePoint) { throw "Frontend contains a symbolic link: $($item.FullName)" }
    if ($item.Name -match '^(\.env(?:\..*)?|node_modules|\.git)$' -or $item.Name -match '\.(map|tsx?|java|pem|key)$') { throw "Refusing unexpected source/secret/cache in frontend output: $($item.FullName)" }
}
$indexText = [IO.File]::ReadAllText((Join-Path $frontPath 'index.html'))
$assetMatches = [regex]::Matches($indexText, '/assets/[^"''\s<>?#]+')
if ($assetMatches.Count -eq 0) { throw 'Frontend index.html has no built /assets/ references.' }
foreach ($match in $assetMatches) {
    if ($match.Value.Contains('..') -or -not (Test-Path -LiteralPath (Join-Path $frontPath $match.Value.TrimStart('/')) -PathType Leaf)) { throw "Missing or unsafe frontend asset: $($match.Value)" }
}

$copyFiles = @(
    @('deploy/linux/INSTALL.md', 'INSTALL.md'),
    @('deploy/linux/install-release.sh', 'deploy/linux/install-release.sh'),
    @('deploy/linux/easyiot.service', 'deploy/linux/easyiot.service'),
    @('deploy/linux/easyiot.env.example', 'deploy/linux/easyiot.env.example'),
    @('front/nginx/default.conf.template', 'nginx/default.conf.template'),
    @('backend/sqls/schema.sql', 'backend/sqls/schema.sql'),
    @('backend/sqls/demo-data.sql', 'backend/sqls/demo-data.sql'),
    @('backend/DEPLOY.md', 'backend/DEPLOY.md'),
    @('tools/deployment-smoke.mjs', 'tools/deployment-smoke.mjs'),
    @('tools/PasswordHash.java', 'tools/PasswordHash.java'),
    @('tools/video-setup.mjs', 'tools/video-setup.mjs'),
    @('tools/telemetry-migrate.mjs', 'tools/telemetry-migrate.mjs'),
    @('tools/lib/telemetry-migration.mjs', 'tools/lib/telemetry-migration.mjs'),
    @('app/README.md', 'docs/MOBILE.md')
)
foreach ($doc in @('VIDEO.md', 'VIDEO_LINUX.md')) { $copyFiles += ,@("docs/$doc", "docs/$doc") }
foreach ($item in @((Get-Item -LiteralPath (Join-Path $projectRoot 'app/dist'))) + @(Get-ChildItem -LiteralPath (Join-Path $projectRoot 'app/dist') -Recurse -Force)) {
    $relative = $item.FullName.Substring((Join-Path $projectRoot 'app/dist').Length).TrimStart('\', '/').Replace('\', '/')
    if ($item.Attributes -band [IO.FileAttributes]::ReparsePoint -or $relative -match '(^|/)\.env|\.(map|tsx?|pem|key)$') { throw 'Unexpected mobile build file' }
    if (-not $item.PSIsContainer) { $copyFiles += ,@("app/dist/$relative", "front/app/$relative") }
}
if (-not (Test-Path -LiteralPath (Join-Path $projectRoot 'app/dist/index.html'))) { throw 'Missing app/dist/index.html' }
foreach ($doc in @('RELEASE.md', 'DEPLOY_LINUX.md', 'ENVIRONMENT_LINUX.md', 'DEPLOY_DOCKER.md', 'DEPLOY_EMQX.md', 'TESTING.md', 'DEPLOYMENT_TESTING.md', 'CLOUD_CONFIGURATION.md', 'TDENGINE.md')) { $copyFiles += ,@("docs/$doc", "docs/$doc") }
foreach ($pair in $copyFiles) { if (-not (Test-Path -LiteralPath (Join-Path $projectRoot $pair[0]) -PathType Leaf)) { throw "Missing release input: $($pair[0])" } }

New-Item -ItemType Directory -Path $outputPath -Force | Out-Null
$stagePath = Join-Path $outputPath ('.release-' + [guid]::NewGuid().ToString('N'))
New-Item -ItemType Directory -Path $stagePath | Out-Null
$utf8 = New-Object Text.UTF8Encoding($false)
try {
    $stagePackage = Join-Path $stagePath $packageName
    New-Item -ItemType Directory -Path (Join-Path $stagePackage 'front') -Force | Out-Null
    Copy-Item -LiteralPath $jarPath -Destination (Join-Path $stagePackage 'app.jar')
    foreach ($item in $frontFiles) {
        $relative = $item.FullName.Substring($frontPath.Length).TrimStart('\', '/')
        $destination = Join-Path (Join-Path $stagePackage 'front') $relative
        if ($item.PSIsContainer) { New-Item -ItemType Directory -Path $destination -Force | Out-Null }
        else {
            New-Item -ItemType Directory -Path (Split-Path -Parent $destination) -Force | Out-Null
            Copy-Item -LiteralPath $item.FullName -Destination $destination
        }
    }
    foreach ($pair in $copyFiles) {
        $destination = Join-Path $stagePackage $pair[1]
        New-Item -ItemType Directory -Path (Split-Path -Parent $destination) -Force | Out-Null
        Copy-Item -LiteralPath (Join-Path $projectRoot $pair[0]) -Destination $destination
    }
    # The installation guide moves from deploy/linux to the root of the archive.
    $installGuide = Join-Path $stagePackage 'INSTALL.md'
    [IO.File]::WriteAllText($installGuide, [IO.File]::ReadAllText($installGuide).Replace('](../../', ']('), $utf8)
    $releaseInfo = [ordered]@{ releaseId = $ReleaseId; createdAtUtc = [DateTime]::UtcNow.ToString('o'); verification = $(if ($SkipBuild) { 'existing-artifacts-not-retested' } else { 'unit-tests-and-build-passed' }); integrationTests = 'not-run-by-packager'; java = 17; runtime = 'Linux JRE 17 + MySQL 8 + TDengine 3 + Nginx' }
    [IO.File]::WriteAllText((Join-Path $stagePackage 'release-info.json'), ($releaseInfo | ConvertTo-Json) + "`n", $utf8)
    $checksumLines = @(Get-ChildItem -LiteralPath $stagePackage -Recurse -File | Sort-Object FullName | ForEach-Object {
        $relative = $_.FullName.Substring($stagePackage.Length + 1).Replace('\', '/')
        '{0}  {1}' -f (Get-FileHash -LiteralPath $_.FullName -Algorithm SHA256).Hash.ToLowerInvariant(), $relative
    })
    [IO.File]::WriteAllText((Join-Path $stagePackage 'SHA256SUMS'), ($checksumLines -join "`n") + "`n", $utf8)
    $stageArchive = Join-Path $stagePath "$packageName.tar.gz"
    Invoke-Checked 'tar' @('-czf', $stageArchive, '-C', $stagePath, $packageName)
    Move-Item -LiteralPath $stagePackage -Destination $packagePath
    Move-Item -LiteralPath $stageArchive -Destination $archivePath
    $archiveHash = (Get-FileHash -LiteralPath $archivePath -Algorithm SHA256).Hash.ToLowerInvariant()
    [IO.File]::WriteAllText("$archivePath.sha256", "$archiveHash  $packageName.tar.gz`n", $utf8)
    Write-Output "Release directory: $packagePath"
    Write-Output "Release archive: $archivePath"
    Write-Output 'Next: upload archive + .sha256; follow docs/RELEASE.md. No server or database was changed.'
} finally {
    # Only remove the random staging directory created above, after checking its absolute parent.
    if ((Split-Path -Parent ([IO.Path]::GetFullPath($stagePath))) -eq $outputPath.TrimEnd('\', '/')) { Remove-Item -LiteralPath $stagePath -Recurse -Force }
}

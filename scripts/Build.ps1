#Requires -Version 7.0
param(
    [Parameter(Mandatory)] [string]$TomcatHome,
    [string]$H2Jar
)

$ErrorActionPreference = 'Stop'
$project = Split-Path -Parent $PSScriptRoot
if (!$H2Jar) { $H2Jar = Join-Path $project 'target/dependencies/h2-2.4.240.jar' }
if (!(Test-Path -LiteralPath $H2Jar -PathType Leaf)) {
    throw 'H2 JDBC driver missing. See README.md or supply -H2Jar.'
}
$H2Jar = (Resolve-Path -LiteralPath $H2Jar).Path
$h2Hash = (Get-FileHash -Algorithm SHA256 -LiteralPath $H2Jar).Hash
if ($h2Hash -ne '29B70E427CC1C40CDC376283ADBB0CC62853073797BB5FE5761F81FE73D57CE0') {
    throw 'H2 JDBC driver SHA-256 mismatch. Use H2 version 2.4.240 from Maven Central.'
}
$tomcat = (Resolve-Path -LiteralPath $TomcatHome).Path
$servletJar = Join-Path $tomcat 'lib/servlet-api.jar'
if (!(Test-Path -LiteralPath $servletJar -PathType Leaf)) {
    throw 'Provide a Tomcat 10.1 directory with lib/servlet-api.jar.'
}

$javaSettings = & java -XshowSettings:properties -version 2>&1
if ($LASTEXITCODE -ne 0) { throw 'Could not start Java. Install JDK 17.' }
$homeLine = $javaSettings | ForEach-Object { $_.ToString() } |
    Where-Object { $_ -match '^\s*java\.home\s*=' } | Select-Object -First 1
if (!$homeLine) { throw 'Could not locate the JDK home.' }
$jdkBin = Join-Path (($homeLine -split '=', 2)[1].Trim()) 'bin'
$suffix = if ($IsWindows) { '.exe' } else { '' }
$javac = Join-Path $jdkBin "javac$suffix"
$jar = Join-Path $jdkBin "jar$suffix"
if (!(Test-Path -LiteralPath $javac -PathType Leaf) -or !(Test-Path -LiteralPath $jar -PathType Leaf)) {
    throw 'The active Java installation must be a JDK with javac and jar.'
}

$target = (New-Item -ItemType Directory -Force -Path (Join-Path $project 'target')).FullName
$stage = Join-Path $target ('.build-' + [guid]::NewGuid().ToString('N'))
$classes = Join-Path $stage 'WEB-INF/classes'
$lib = Join-Path $stage 'WEB-INF/lib'
$war = Join-Path $target 'campus-activity-system.war'
$sources = @(Get-ChildItem -LiteralPath (Join-Path $project 'src/main/java') -Recurse -Filter '*.java' |
    ForEach-Object FullName)

try {
    New-Item -ItemType Directory -Path $classes -Force | Out-Null
    $classpath = @($servletJar, $H2Jar) -join [IO.Path]::PathSeparator
    & $javac --release 17 -encoding UTF-8 -classpath $classpath -d $classes @sources
    if ($LASTEXITCODE -ne 0) { throw 'Java compilation failed.' }
    Copy-Item -LiteralPath (Join-Path $project 'src/main/resources/db') -Destination $classes -Recurse
    $archive = New-Item -ItemType Directory -Path (Join-Path $classes 'experiments')
    foreach ($sample in 'integration/geofence.csv','integration/permissions.csv','integration/state.csv',
            'v0.5.0/before.csv','v0.5.0/after.csv') {
        Copy-Item -LiteralPath (Join-Path $project "docs/experiments/$sample") -Destination $archive.FullName
    }
    New-Item -ItemType Directory -Path $lib | Out-Null
    Copy-Item -LiteralPath $H2Jar -Destination (Join-Path $lib 'h2-2.4.240.jar')

    $stagedWar = Join-Path $stage 'campus-activity-system.war'
    $webapp = Join-Path $project 'src/main/webapp'
    & $jar --create --file $stagedWar -C $webapp . -C $stage 'WEB-INF/classes' -C $stage 'WEB-INF/lib'
    if ($LASTEXITCODE -ne 0) { throw 'WAR packaging failed.' }
    Move-Item -LiteralPath $stagedWar -Destination $war -Force
    Write-Host "Built $war"
} finally {
    if (Test-Path -LiteralPath $stage) {
        $resolvedStage = (Resolve-Path -LiteralPath $stage).Path
        if ($resolvedStage -eq $stage -and (Split-Path -Parent $resolvedStage) -eq $target) {
            Remove-Item -LiteralPath $resolvedStage -Recurse -Force
        }
    }
}

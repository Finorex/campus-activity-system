#Requires -Version 7.0
param([Parameter(Mandatory)] [string]$TomcatHome)

$ErrorActionPreference = 'Stop'
$project = Split-Path -Parent $PSScriptRoot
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
$war = Join-Path $target 'campus-activity-system.war'
$sources = @(Get-ChildItem -LiteralPath (Join-Path $project 'src/main/java') -Recurse -Filter '*.java' |
    ForEach-Object FullName)

try {
    New-Item -ItemType Directory -Path $classes -Force | Out-Null
    & $javac --release 17 -encoding UTF-8 -classpath $servletJar -d $classes @sources
    if ($LASTEXITCODE -ne 0) { throw 'Java compilation failed.' }

    $stagedWar = Join-Path $stage 'campus-activity-system.war'
    $webapp = Join-Path $project 'src/main/webapp'
    & $jar --create --file $stagedWar -C $webapp . -C $stage 'WEB-INF/classes'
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

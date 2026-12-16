#Requires -Version 7.0
param(
    [Parameter(Mandatory)] [string]$TomcatHome,
    [ValidateRange(1024, 65535)] [int]$Port = 18081,
    [string]$H2Jar,
    [string]$DataDirectory
)

$ErrorActionPreference = 'Stop'
$project = Split-Path -Parent $PSScriptRoot
$tomcat = (Resolve-Path -LiteralPath $TomcatHome).Path
& (Join-Path $PSScriptRoot 'Build.ps1') -TomcatHome $tomcat -H2Jar $H2Jar

$base = Join-Path $project "target/tomcat-$Port"
foreach ($directory in @('conf', 'logs', 'temp', 'webapps', 'work')) {
    New-Item -ItemType Directory -Path (Join-Path $base $directory) -Force | Out-Null
}
Get-ChildItem -LiteralPath (Join-Path $tomcat 'conf') | Copy-Item -Destination (Join-Path $base 'conf') -Recurse -Force
$config = Join-Path $base 'conf/server.xml'
$server = [xml](Get-Content -LiteralPath $config -Raw)
$server.DocumentElement.SetAttribute('port', '-1')
$service = $server.SelectSingleNode('/Server/Service')
foreach ($connector in @($service.SelectNodes('Connector'))) {
    $null = $service.RemoveChild($connector)
}
$connector = $server.CreateElement('Connector')
$connector.SetAttribute('protocol', 'HTTP/1.1')
$connector.SetAttribute('address', '127.0.0.1')
$connector.SetAttribute('port', "$Port")
$null = $service.InsertBefore($connector, $service.SelectSingleNode('Engine'))
$hostNode = $server.SelectSingleNode('/Server/Service/Engine/Host')
$hostNode.SetAttribute('unpackWARs', 'false')
$server.Save($config)

Copy-Item -LiteralPath (Join-Path $project 'target/campus-activity-system.war') -Destination (Join-Path $base 'webapps') -Force
$classpath = @((Join-Path $tomcat 'bin/bootstrap.jar'), (Join-Path $tomcat 'bin/tomcat-juli.jar')) -join [IO.Path]::PathSeparator
$loggingConfig = Join-Path $base 'conf/logging.properties'
$tempDirectory = Join-Path $base 'temp'
if (!$DataDirectory) { $DataDirectory = Join-Path $base 'data' }
$dataPath = (New-Item -ItemType Directory -Path $DataDirectory -Force).FullName
Write-Host "Starting Tomcat at http://127.0.0.1:$Port/campus-activity-system/ (Ctrl+C to stop)"
& java "-Dcatalina.home=$tomcat" "-Dcatalina.base=$base" "-Djava.io.tmpdir=$tempDirectory" "-Dcampus.dataDir=$dataPath" `
    "-Djava.util.logging.config.file=$loggingConfig" '-Djava.util.logging.manager=org.apache.juli.ClassLoaderLogManager' `
    -classpath $classpath org.apache.catalina.startup.Bootstrap start
if ($LASTEXITCODE -ne 0) { throw "Tomcat exited with code $LASTEXITCODE." }

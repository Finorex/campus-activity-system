#Requires -Version 7.0
param([uri]$BaseUrl = 'http://127.0.0.1:18081/campus-activity-system/')

$ErrorActionPreference = 'Stop'
$base = $BaseUrl.AbsoluteUri.TrimEnd('/')

$homePage = Invoke-WebRequest -Uri "$base/" -TimeoutSec 10
if ($homePage.StatusCode -ne 200 -or $homePage.Content -notmatch '<html lang="zh-CN">') {
    throw 'The project homepage is missing or does not identify its language.'
}

if (!$homePage.Content.Contains('集趣校园') -or !$homePage.Content.Contains('校园风景轮播')) {
    throw 'Missing live campus homepage.'
}
foreach ($asset in 'campus.js', 'campus.css', 'icons.svg', 'poster0.svg', 'campus3.jpg') {
    $resource = Invoke-WebRequest -Uri "$base/assets/$asset" -TimeoutSec 10
    if ($resource.StatusCode -ne 200) { throw "Missing $asset" }
}

$stylesheet = Invoke-WebRequest -Uri "$base/assets/site.css" -TimeoutSec 10
if ($stylesheet.StatusCode -ne 200 -or $stylesheet.Headers['Content-Type'] -notmatch 'text/css') {
    throw 'The homepage stylesheet did not load as CSS.'
}

$locationPage = Invoke-WebRequest -Uri "$base/location.html" -TimeoutSec 10
$locationScript = Invoke-WebRequest -Uri "$base/assets/location.js" -TimeoutSec 10
if (!$homePage.Content.Contains('/location.html') -or !$locationPage.Content.Contains('src="assets/location.js"') -or
    $locationScript.Headers['Content-Type'] -notmatch 'javascript') {
    throw 'The location probe or its script did not load.'
}

$fenceScript = Invoke-WebRequest -Uri "$base/assets/geofence.js" -TimeoutSec 10
if ($fenceScript.Headers['Content-Type'] -notmatch 'javascript') { throw 'Missing geofence script.' }

$health = Invoke-WebRequest -Uri "$base/health" -TimeoutSec 10
if ($health.StatusCode -ne 200 -or $health.Headers['Content-Type'] -notmatch 'application/json' -or
    (ConvertFrom-Json -InputObject $health.Content).status -ne 'ok') {
    throw 'The health endpoint must return HTTP 200 with JSON status ok.'
}

$missing = Invoke-WebRequest -Uri "$base/not-a-project-route" -TimeoutSec 10 -SkipHttpErrorCheck
if ($missing.StatusCode -ne 404) { throw 'Unknown paths must return HTTP 404.' }

Write-Host 'PASS: homepage, stylesheet, location probe, health JSON, and unknown path.'

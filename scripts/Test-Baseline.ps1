#Requires -Version 7.4
param([Parameter(Mandatory)] [string]$TomcatHome, [string]$H2Jar,
    [ValidateSet(50, 100, 200, 300, 400, 500)] [int]$MaxStudents = 50)

$ErrorActionPreference = 'Stop'
$project = Split-Path -Parent $PSScriptRoot
$tomcat = (Resolve-Path -LiteralPath $TomcatHome).Path
if (!$H2Jar) { $H2Jar = Join-Path $project 'target/dependencies/h2-2.4.240.jar' }
$H2Jar = (Resolve-Path -LiteralPath $H2Jar).Path
if ((Get-FileHash -Algorithm SHA256 -LiteralPath $H2Jar).Hash -ne '29B70E427CC1C40CDC376283ADBB0CC62853073797BB5FE5761F81FE73D57CE0') {
    throw 'Expected the H2 2.4.240 driver from README.md.'
}
$run = Join-Path $project ('target/baseline/' + [guid]::NewGuid().ToString('N'))
$data = Join-Path $run 'data'
$out = (New-Item -Path (Join-Path $run 'results') -ItemType Directory -Force).FullName
$classes = Join-Path $run 'classes'
$source = Join-Path $project 'src/main/java/edu/campus/activity'
$classpath = @($classes, (Join-Path $project 'src/main/resources'), $H2Jar) -join [IO.Path]::PathSeparator
$demoPassword = [Convert]::ToHexString([Security.Cryptography.RandomNumberGenerator]::GetBytes(24))
$code = [Security.Cryptography.RandomNumberGenerator]::GetInt32(1000000).ToString('D6')
. (Join-Path $PSScriptRoot 'Test-Server.ps1')

function Invoke-BaselineJava([string]$ClassName, [string[]]$Arguments) {
    $info = [Diagnostics.ProcessStartInfo]::new('java')
    $info.UseShellExecute = $false
    $info.CreateNoWindow = $true
    foreach ($item in @('-cp', $classpath, "edu.campus.activity.$ClassName") + $Arguments) {
        $info.ArgumentList.Add($item)
    }
    $info.Environment['BASELINE_PASSWORD'] = $demoPassword
    $info.Environment['BASELINE_CODE'] = $code
    $process = [Diagnostics.Process]::Start($info)
    try {
        $process.WaitForExit()
        if ($process.ExitCode -ne 0) { throw "$ClassName failed." }
    } finally {
        $process.Dispose()
    }
}

function Test-AccessRules {
    $guest = [Microsoft.PowerShell.Commands.WebRequestSession]::new()
    $student = Open-Account 'test-101' 'Test 101'
    $other = Open-Account 'test-102' 'Test 102'
    $organizer = Open-Account 'demo-organizer2' '活动组织工作台'
    $admin = Open-Account 'demo-admin' '活动审核工作台'
    $cases = @(
        @(301, 'guest', $guest, '/login', '/check-in', 401, '请先登录'),
        @(302, 'not_registered', $other, '/', '/check-in', 403, '只有已报名'),
        @(303, 'other_organizer', $organizer, '/organizer', '/open-checkin', 404, '找不到可签到的活动'),
        @(304, 'expired', $student, '/', '/check-in', 409, '尚未生成或已过期'),
        @(305, 'repeat', $student, '/', '/check-in', 409, '请勿重复提交'),
        @(306, 'student_opens', $student, '/', '/open-checkin', 403, '无权'),
        @(307, 'admin_checks_in', $admin, '/admin', '/check-in', 403, '无权'),
        @(308, 'missing_csrf', $student, '/', '/check-in', 403, '表单已失效'),
        @(309, 'valid', $student, '/', '/check-in', 200, '签到成功')
    )
    foreach ($case in $cases) {
        if ($case.Count -ne 7) { throw 'Expected seven fields per permission scenario.' }
        $id, $name, $session, $page, $path, $expected, $message = $case
        $fields = @{ activityId = $id; code = $code }
        if ($name -eq 'missing_csrf') {
            $reply = Invoke-WebRequest -Uri "$($server.Base)/app$path" -Method Post -Body $fields -WebSession $session `
                -SkipHttpErrorCheck -TimeoutSec 15 -NoProxy
        } else {
            $reply = Send-Form $path $session (Get-Page $page $session) $fields
        }
        [pscustomobject]@{
            activity = $id; scenario = $name; expected = $expected; http = $reply.StatusCode
            expected_message = $message; matched = $reply.Content.Contains($message)
        }
    }
}

function Test-FenceRules {
    $student = Open-Account 'test-101' 'Test 101'
    $owner = Open-Account 'demo-organizer' '活动组织工作台'
    $page = Get-Page '/registrations' $student
    Assert-Page $page 200 '定位并签到'
    $id = 400
    foreach ($sample in Import-Csv (Join-Path $out 'geofence.csv')) {
        $id++
        $fields = @{activityId = $id; code = $code}
        if ($sample.sample -ne 'missing-fix') {
            $fields.latitude = $sample.lat
            $fields.longitude = $sample.lon
            $fields.accuracy = $sample.accuracy_m
        }
        $expected, $message = switch ($sample.expected) {
            'ALLOW'   { 200; '签到成功' }
            'OUTSIDE' { 403; '签到范围外' }
            'RETRY'   { 409; '重新定位' }
            'NO_FIX'  { 400; if ($sample.sample -eq 'missing-fix') { '需要定位' } else { '定位数据无效' } }
            default   { throw 'Unrecognized geofence decision.' }
        }
        $reply = Send-Form '/check-in' $student $page $fields
        [pscustomobject]@{activity=$id; scenario=$sample.sample; expected=$expected; http=$reply.StatusCode
            matched=$reply.Content.Contains($message)}
    }
    $retry = @{activityId=412; code=$code; latitude='0.0005395930'; longitude='0'; accuracy='67.3'}
    Assert-Page (Send-Form '/check-in' $student $page $retry) 409 '重新定位'
    foreach ($invalid in @('NaN', 'Infinity', '91', '-90.1')) {
        $bad = $retry.Clone()
        $bad.latitude = $invalid
        Assert-Page (Send-Form '/check-in' $student $page $bad) 400 '定位数据无效'
    }
    Assert-Page (Get-Page '/roster?activityId=412' $owner) 200 '已签到 0 / 1'
    $retry.accuracy = '20.3'
    Assert-Page (Send-Form '/check-in' $student $page $retry) 200 '签到成功'
    Assert-Page (Send-Form '/check-in' $student $page $retry) 409 '请勿重复提交'
    Assert-Page (Get-Page '/roster?activityId=412' $owner) 200 '已签到 1 / 1'
    Write-Host 'PASS: boundary and invalid fixes left 0 records, retry succeeded, duplicate left exactly 1.'
}

Write-Host "Output: $out"
$javaSources = @((Join-Path $source 'CampusStore.java'), (Join-Path $source 'EnrollmentService.java'),
    (Join-Path $source 'Passwords.java'), (Join-Path $source 'Geofence.java'),
    (Join-Path $project 'tests/GeofenceExperiment.java'), (Join-Path $project 'tests/BaselineData.java'),
    (Join-Path $project 'tests/RegistrationLoad.java'))
& javac --release 17 -encoding UTF-8 -cp $classpath -d $classes @javaSources
if ($LASTEXITCODE -ne 0) { throw 'Baseline compilation failed.' }
Invoke-BaselineJava GeofenceExperiment @($out)
Invoke-BaselineJava BaselineData @('prepare', $data, $out, $MaxStudents)
$server = $null
try {
    $server = Start-TestServer
    Wait-TestServer $server
    Test-AccessRules | Export-Csv (Join-Path $out 'permissions.csv') -UseQuotes AsNeeded
    Test-FenceRules | Export-Csv (Join-Path $out 'fence-http.csv') -UseQuotes AsNeeded
    Write-Host "Saved permission and fence responses. Preparing up to $MaxStudents independent sessions."
    Invoke-BaselineJava RegistrationLoad @(([uri]$server.Base).Port, $out, $MaxStudents)
} finally {
    Stop-TestServer $server
}
Invoke-BaselineJava BaselineData @('verify', $data, $out, $MaxStudents)
& (Join-Path $PSScriptRoot 'Measure-Baseline.ps1') -Results $out

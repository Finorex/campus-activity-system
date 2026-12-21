#Requires -Version 7.0
param([Parameter(Mandatory)] [string]$TomcatHome, [string]$H2Jar)

$ErrorActionPreference = 'Stop'
$project = Split-Path -Parent $PSScriptRoot
$tomcat = (Resolve-Path -LiteralPath $TomcatHome).Path
if ($H2Jar) { $H2Jar = (Resolve-Path -LiteralPath $H2Jar).Path }
$data = Join-Path $project ('target/release-check/' + [guid]::NewGuid().ToString('N'))
$demoPassword = [Convert]::ToHexString([Security.Cryptography.RandomNumberGenerator]::GetBytes(24))

function Start-TestServer {
    $portFinder = [Net.Sockets.TcpListener]::new([Net.IPAddress]::Loopback, 0)
    $portFinder.Start()
    try { $port = $portFinder.LocalEndpoint.Port } finally { $portFinder.Stop() }

    $info = [Diagnostics.ProcessStartInfo]::new()
    $info.FileName = (Get-Process -Id $PID).Path
    $info.UseShellExecute = $false
    $info.CreateNoWindow = $true
    $info.RedirectStandardOutput = $true
    $info.RedirectStandardError = $true
    foreach ($argument in @('-NoProfile', '-File', (Join-Path $PSScriptRoot 'Start-Local.ps1'),
            '-TomcatHome', $tomcat, '-Port', "$port", '-DataDirectory', $data)) {
        $info.ArgumentList.Add($argument)
    }
    if ($H2Jar) {
        $info.ArgumentList.Add('-H2Jar')
        $info.ArgumentList.Add($H2Jar)
    }
    $info.Environment['CAMPUS_DEMO_PASSWORD'] = $demoPassword
    $worker = [Diagnostics.Process]::Start($info)
    return @{
        Process = $worker
        Output = $worker.StandardOutput.ReadToEndAsync()
        Errors = $worker.StandardError.ReadToEndAsync()
        Base = "http://127.0.0.1:$port/campus-activity-system"
    }
}

function Stop-TestServer($Server) {
    if (!$Server) { return }
    if (!$Server.Process.HasExited) { $Server.Process.Kill($true) }
    $Server.Process.WaitForExit()
    $Server.Process.Dispose()
}

function Wait-TestServer($Server) {
    $deadline = [datetime]::UtcNow.AddSeconds(40)
    while ([datetime]::UtcNow -lt $deadline -and !$Server.Process.HasExited) {
        try {
            $page = Invoke-WebRequest -Uri "$($Server.Base)/app/" -TimeoutSec 2 -SkipHttpErrorCheck
            if ($page.StatusCode -eq 200 -and $page.Content.Contains('校园摄影交流会')) { return }
        } catch [System.Net.Http.HttpRequestException], [System.OperationCanceledException] {
            # Tomcat can open the port before database initialization has finished.
        }
        Start-Sleep -Milliseconds 250
    }
    throw 'The application did not become ready with its demo data.'
}

function Get-Page($Path, $Session) {
    Invoke-WebRequest -Uri "$($server.Base)/app$Path" -WebSession $Session -SkipHttpErrorCheck -TimeoutSec 15
}

function Assert-Page($Response, [int]$Status, [string]$Expected) {
    if ($Response.StatusCode -ne $Status -or !$Response.Content.Contains($Expected)) {
        throw "Expected HTTP $Status with '$Expected'; received HTTP $($Response.StatusCode)."
    }
}

function Send-Form($Path, $Session, $Page, [hashtable]$Fields) {
    $match = [regex]::Match($Page.Content, "name='csrf' value='([^']+)'")
    if (!$match.Success) { throw 'No CSRF token was rendered.' }
    $body = $Fields.Clone()
    $body.csrf = $match.Groups[1].Value
    $argsForRequest = @{
        Method = 'Post'; Uri = "$($server.Base)/app$Path"; Body = $body; WebSession = $Session
        ContentType = 'application/x-www-form-urlencoded; charset=utf-8'; SkipHttpErrorCheck = $true; TimeoutSec = 15
    }
    Invoke-WebRequest @argsForRequest
}

function Open-Account($Username, $Landing) {
    $session = [Microsoft.PowerShell.Commands.WebRequestSession]::new()
    $login = Get-Page '/login' $session
    Assert-Page (Send-Form '/login' $session $login @{ username = $Username; password = $demoPassword }) 200 $Landing
    $session
}

function Find-Activity($Page, $Title) {
    $heading = '<h3>' + [Net.WebUtility]::HtmlEncode($Title) + '</h3>'
    foreach ($article in [regex]::Matches($Page.Content, '(?s)<article class="card" data-activity-id="([0-9]+)">.*?</article>')) {
        if ($article.Value.Contains($heading)) { return $article.Groups[1].Value }
    }
    throw "Activity '$Title' is missing."
}

function Assert-Hidden($Page, $Title) {
    if ($Page.Content.Contains("<h3>$Title</h3>")) {
        throw "Unpublished activity '$Title' appeared in the student catalog."
    }
}

function Read-CheckInCode($Page) {
    Assert-Page $Page 200 '签到码已生成'
    $match = [regex]::Match($Page.Content, "<strong class='checkin-code'>([0-9]{6})</strong>")
    if (!$match.Success) { throw 'Expected a six-digit code visible to the event owner.' }
    $match.Groups[1].Value
}

$server = $null
try {
    $server = Start-TestServer
    Wait-TestServer $server
    & (Join-Path $PSScriptRoot 'Test-Smoke.ps1') -BaseUrl "$($server.Base)/"

    $guest = [Microsoft.PowerShell.Commands.WebRequestSession]::new()
    Assert-Page (Get-Page '/admin' $guest) 401 '请先登录'
    $organizer = Open-Account 'demo-organizer' '活动组织工作台'
    $admin = Open-Account 'demo-admin' '活动审核工作台'
    $student = Open-Account 'demo-student' '演示学生一'
    $otherStudent = Open-Account 'demo-student2' '演示学生二'
    Assert-Page (Get-Page '/admin' $student) 403 '无权'

    $zone = [TimeZoneInfo]::FindSystemTimeZoneById('Asia/Shanghai')
    $now = [TimeZoneInfo]::ConvertTimeFromUtc([datetime]::UtcNow, $zone)
    $dateFormat = "yyyy-MM-dd'T'HH:mm"
    $draft = @{
        title = '单席位演示讲座'
        category = '讲座'
        location = '教学楼 101'
        description = '三角色端到端检查'
        registrationStart = $now.AddHours(-1).ToString($dateFormat)
        registrationEnd = $now.AddHours(1).ToString($dateFormat)
        eventStart = $now.AddHours(2).ToString($dateFormat)
        eventEnd = $now.AddHours(3).ToString($dateFormat)
        capacity = '1'
    }
    $organizerPage = Get-Page '/organizer' $organizer
    $invalid = $draft.Clone()
    $invalid.eventEnd = $invalid.eventStart
    Assert-Page (Send-Form '/submit' $organizer $organizerPage $invalid) 400 '请检查报名和举办时段'
    $organizerPage = Send-Form '/submit' $organizer $organizerPage $draft
    Assert-Page $organizerPage 200 '活动已提交'
    Assert-Hidden (Get-Page '/' $student) $draft.title

    $adminPage = Get-Page '/admin' $admin
    $activity = Find-Activity $adminPage $draft.title
    Assert-Page (Send-Form '/register' $student (Get-Page '/' $student) @{ activityId = $activity }) 404 '找不到已发布的活动'
    Assert-Page (Send-Form '/review' $admin $adminPage @{ activityId = $activity; decision = 'approve' }) 200 '审核结果已保存'
    Assert-Page (Send-Form '/review' $admin $adminPage @{ activityId = $activity; decision = 'approve' }) 409 '已审核'
    Assert-Page (Get-Page '/' $student) 200 $draft.title

    $rejected = $draft.Clone()
    $rejected.title = '驳回后不可见的活动'
    Assert-Page (Send-Form '/submit' $organizer $organizerPage $rejected) 200 '活动已提交'
    $adminPage = Get-Page '/admin' $admin
    $rejectedId = Find-Activity $adminPage $rejected.title
    Assert-Page (Send-Form '/review' $admin $adminPage @{ activityId = $rejectedId; decision = 'reject' }) 200 '审核结果已保存'
    Assert-Hidden (Get-Page '/' $student) $rejected.title

    $future = $draft.Clone()
    $future.title = '明天才开放报名的活动'
    $future.registrationStart = $now.AddDays(1).ToString($dateFormat)
    $future.registrationEnd = $now.AddDays(2).ToString($dateFormat)
    $future.eventStart = $now.AddDays(3).ToString($dateFormat)
    $future.eventEnd = $now.AddDays(4).ToString($dateFormat)
    Assert-Page (Send-Form '/submit' $organizer $organizerPage $future) 200 '活动已提交'
    $adminPage = Get-Page '/admin' $admin
    $futureId = Find-Activity $adminPage $future.title
    Assert-Page (Send-Form '/review' $admin $adminPage @{ activityId = $futureId; decision = 'approve' }) 200 '审核结果已保存'
    Assert-Page (Send-Form '/register' $student (Get-Page '/' $student) @{ activityId = $futureId }) 409 '不在活动报名时段'
    Write-Host 'PASS: three role logins, access restrictions, draft validation, approval, rejection, registration window.'

    $requestWithoutToken = @{
        Method = 'Post'; Uri = "$($server.Base)/app/register"; WebSession = $student
        Body = @{ activityId = $activity }; SkipHttpErrorCheck = $true; TimeoutSec = 15
    }
    Assert-Page (Invoke-WebRequest @requestWithoutToken) 403 '表单已失效'
    $page = Send-Form '/register' $student (Get-Page '/' $student) @{ activityId = $activity }
    Assert-Page $page 200 '报名成功'
    Assert-Page $page 200 '已报名'
    Assert-Page (Send-Form '/register' $student $page @{ activityId = $activity }) 409 '已经报名'
    Assert-Page (Send-Form '/register' $otherStudent (Get-Page '/' $otherStudent) @{ activityId = $activity }) 409 '名额已满'
    Assert-Page (Get-Page "/roster?activityId=$activity" $organizer) 200 '<td>demo-student</td>'
    Assert-Page (Get-Page "/roster?activityId=$activity" $student) 403 '无权'

    $page = Send-Form '/cancel' $student $page @{ activityId = $activity }
    Assert-Page $page 200 '报名已取消'
    Assert-Page $page 200 '已取消'
    Assert-Page (Get-Page "/roster?activityId=$activity" $organizer) 200 '暂无有效报名'
    Assert-Page (Send-Form '/register' $otherStudent (Get-Page '/' $otherStudent) @{ activityId = $activity }) 200 '报名成功'
    Write-Host 'PASS: CSRF requirement, registration, duplicate and capacity checks, roster restriction, cancellation and seat reuse.'

    $otherOwner = Open-Account 'demo-organizer2' '活动组织工作台'
    $page = Get-Page '/registrations' $student
    Assert-Page $page 200 '确认签到'
    $onsite = Find-Activity $page '现场签到体验课'
    $roster = "/roster?activityId=$onsite"
    $event = @{ activityId = $onsite }
    $inputCode = @{ activityId = $onsite; code = '000000' }
    Assert-Page (Get-Page $roster $organizer) 200 '已签到 0 / 1'
    Assert-Page (Get-Page $roster $otherOwner) 404 '未找到你管理的活动'
    Assert-Page (Send-Form '/open-checkin' $otherOwner (Get-Page '/organizer' $otherOwner) $event) 404 '找不到可签到的活动'
    Assert-Page (Send-Form '/open-checkin' $student $page $event) 403 '无权'
    Assert-Page (Send-Form '/open-checkin' $organizer $organizerPage @{ activityId = $activity }) 409 '举办期间'
    Assert-Page (Send-Form '/open-checkin' $organizer $organizerPage @{ activityId = $rejectedId }) 404 '找不到可签到的活动'
    Assert-Page (Get-Page '/check-in' $student) 405 '请从页面提交'
    Assert-Page (Send-Form '/check-in' $guest (Get-Page '/login' $guest) $inputCode) 401 '请先登录'
    Assert-Page (Send-Form '/check-in' $admin $adminPage $inputCode) 403 '无权'
    Assert-Page (Send-Form '/check-in' $student $page $inputCode) 409 '尚未生成或已过期'
    Assert-Page (Send-Form '/check-in' $student $page @{ activityId = $onsite; code = '12x' }) 400 '六位数字'
    $requestWithoutToken.Uri = "$($server.Base)/app/check-in"
    $requestWithoutToken.Body = $inputCode
    Assert-Page (Invoke-WebRequest @requestWithoutToken) 403 '表单已失效'
    Write-Host 'PASS: owner isolation, event status/time, method, session, role, CSRF, unopened and malformed code.'

    $inputCode.code = Read-CheckInCode (Send-Form '/open-checkin' $organizer $organizerPage $event)
    $newCode = Read-CheckInCode (Send-Form '/open-checkin' $organizer $organizerPage $event)
    Assert-Page (Send-Form '/check-in' $student $page $inputCode) 409 '签到码不正确'
    $inputCode.code = $newCode
    Assert-Page (Send-Form '/check-in' $otherStudent (Get-Page '/' $otherStudent) $inputCode) 403 '只有已报名'
    Assert-Page (Get-Page $roster $organizer) 200 '已签到 0 / 1 · 未签到 1 · 到场率 0.0%'
    Assert-Page (Send-Form '/check-in' $student $page $inputCode) 200 '签到成功'
    Assert-Page (Send-Form '/check-in' $student $page $inputCode) 409 '请勿重复提交'
    Assert-Page (Get-Page $roster $organizer) 200 '已签到 1 / 1 · 未签到 0 · 到场率 100.0%'
    Write-Host 'PASS: old code rejected, unregistered denied, attendance 0/1 -> 1/1, duplicate rejected.'

    Stop-TestServer $server
    $server = $null
    $server = Start-TestServer
    Wait-TestServer $server
    $otherStudent = Open-Account 'demo-student2' '演示学生二'
    $afterRestart = Get-Page '/registrations' $otherStudent
    Assert-Page $afterRestart 200 $draft.title
    Assert-Page $afterRestart 200 '已报名'
    $student = Open-Account 'demo-student' '演示学生一'
    Assert-Page (Get-Page '/registrations' $student) 200 '已取消'
    Assert-Page (Get-Page '/registrations' $student) 200 '已签到 ·'
    $organizer = Open-Account 'demo-organizer' '活动组织工作台'
    Assert-Page (Get-Page $roster $organizer) 200 '已签到 1 / 1'
    Write-Host 'PASS: activity, registration states, check-in and attendance persist across a server restart.'
} catch {
    if ($server) {
        Stop-TestServer $server
        $server.Errors.GetAwaiter().GetResult() -split '\r?\n' |
            Select-Object -Last 16 | ForEach-Object { Write-Host $_ }
        $server = $null
    }
    throw
} finally {
    Stop-TestServer $server
}

$classes = Join-Path $data 'test-classes'
$source = Join-Path $project 'src/main/java/edu/campus/activity'
if (!$H2Jar) { $H2Jar = Join-Path $project 'target/dependencies/h2-2.4.240.jar' }
$classpath = @($classes, (Join-Path $project 'src/main/resources'), $H2Jar) -join [IO.Path]::PathSeparator
& javac --release 17 -encoding UTF-8 -cp $classpath -d $classes (Join-Path $source 'CampusStore.java') `
    (Join-Path $source 'Passwords.java') (Join-Path $project 'tests/CheckInCheck.java')
if ($LASTEXITCODE -ne 0) { throw 'Could not compile the check-in test.' }
& java -cp $classpath edu.campus.activity.CheckInCheck (Join-Path $data 'clock-db')
if ($LASTEXITCODE -ne 0) { throw 'Check-in boundary or concurrency test failed.' }

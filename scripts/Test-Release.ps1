#Requires -Version 7.0
param([Parameter(Mandatory)] [string]$TomcatHome, [string]$H2Jar)

$ErrorActionPreference = 'Stop'
$project = Split-Path -Parent $PSScriptRoot
& (Join-Path $project 'tests/Test-Layers.ps1')
$tomcat = (Resolve-Path -LiteralPath $TomcatHome).Path
if ($H2Jar) { $H2Jar = (Resolve-Path -LiteralPath $H2Jar).Path }
$data = Join-Path $project ('target/release-check/' + [guid]::NewGuid().ToString('N'))
$demoPassword = [Convert]::ToHexString([Security.Cryptography.RandomNumberGenerator]::GetBytes(24))

. (Join-Path $PSScriptRoot 'Test-Server.ps1')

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

$classes = Join-Path $data 'test-classes'
$source = Join-Path $project 'src/main/java'
if (!$H2Jar) { $H2Jar = Join-Path $project 'target/dependencies/h2-2.4.240.jar' }
$classpath = @($classes, (Join-Path $project 'src/main/resources'), $H2Jar) -join [IO.Path]::PathSeparator
& javac --release 17 -encoding UTF-8 -cp $classpath -sourcepath $source -d $classes (Join-Path $project 'tests/CheckInCheck.java') (Join-Path $project 'tests/EnrollmentCheck.java') (Join-Path $project 'tests/LoginThrottleCheck.java')
if ($LASTEXITCODE -ne 0) { throw 'Could not compile the release tests.' }
& java -cp $classpath edu.campus.activity.LoginThrottleCheck
if ($LASTEXITCODE -ne 0) { throw 'Login throttling test failed.' }

$server = $null
try {
    $server = Start-TestServer
    Wait-TestServer $server
    & (Join-Path $PSScriptRoot 'Test-Smoke.ps1') -BaseUrl "$($server.Base)/"

    $guest = [Microsoft.PowerShell.Commands.WebRequestSession]::new()
    $form = Get-Page '/login' $guest
    Assert-Page (Send-Form '/preview' $guest $form @{role='admin'}) 404 '未找到此操作'
    $invalid = @{username='unregistered';password=$demoPassword}
    1..5 | ForEach-Object { Assert-Page (Send-Form '/login' $guest $form $invalid) 401 '账号或密码不正确' }
    $invalid.username = 'UNREGISTERED'
    $limited = Send-Form '/login' $guest $form $invalid
    Assert-Page $limited 429 '登录尝试过于频繁'
    if ($limited.Headers['Retry-After'] -notcontains '60') { throw 'Retry-After missing.' }
    Write-Host 'PASS: local mode refuses role preview, rate-limits repeated login failures.'
    Assert-Page (Get-Page '/admin' $guest) 401 '请先登录'
    $organizer = Open-Account 'demo-organizer' '活动组织工作台'
    $admin = Open-Account 'demo-admin' '活动审核工作台'
    $student = Open-Account 'demo-student' '演示学生一'
    $otherStudent = Open-Account 'demo-student2' '演示学生二'
    Assert-Page (Get-Page '/admin' $student) 403 '无权'

    $simulation = '/api/geofence?radius=100&distance=60&accuracy='
    foreach ($path in '/experiments', ($simulation + '20.3')) {
        Assert-Page (Get-Page $path $guest) 401 '请先登录'
        Assert-Page (Get-Page $path $student) 403 '无权'
        Assert-Page (Get-Page $path $organizer) 403 '无权'
    }
    $lab = Get-Page '/experiments' $admin
    Assert-Page $lab 200 '电子围栏模拟器'
    Assert-Page $lab 200 '5 / 11'
    Assert-Page $lab 200 '11 / 11'
    if ($lab.Headers['Cache-Control'] -notcontains 'no-store') { throw 'Expected private no-store page.' }
    Assert-Page (Get-Page '/experiments?tab=access' $admin) 200 '9 / 9'
    $load = Get-Page '/experiments?tab=load' $admin
    Assert-Page $load 200 '186.625 / 208.522 / 203.461'
    Assert-Page $load 200 '1834.004 / 1775.53 / 1660.448'
    Assert-Page (Get-Page '/experiments?tab=unknown' $admin) 404 '未找到该实验'
    Assert-Page (Get-Page ($simulation + '20.3') $admin) 200 '"ALLOW"'
    Assert-Page (Get-Page ($simulation + '40') $admin) 200 '"RETRY"'
    Assert-Page (Get-Page ($simulation + '67.3') $admin) 200 '"RETRY"'
    Assert-Page (Get-Page '/api/geofence?radius=100&distance=180&accuracy=16.4' $admin) 200 '"OUTSIDE"'
    foreach ($bad in '0','NaN','-1','Infinity','') {
        Assert-Page (Get-Page ($simulation + $bad) $admin) 400 '模拟参数无效'
    }
    Write-Host 'PASS: admin-only experiment center, archived metrics, cache controls and simulation decisions.'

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
        eventStart = $now.AddHours(4).ToString($dateFormat)
        eventEnd = $now.AddHours(5).ToString($dateFormat)
        capacity = '1'
    }
    $organizerPage = Get-Page '/organizer' $organizer
    Assert-Page $organizerPage 200 '用当前位置填入中心'
    $draft.host = '科技社'
    $draft.agenda = "14:00 集合 欢迎参加`n14:10 <流程>"
    $draft.notes = '须知 <测试>'
    $draft.cover = 'campus5'
    $invalidCover = $draft.Clone()
    $invalidCover.cover = '../invalid'
    Assert-Page (Send-Form '/submit' $organizer $organizerPage $invalidCover) 400 '封面无效'
    $fenced = $draft.Clone()
    $fenced.title = '定位签到讲座'
    $fenced.centerLat = '31.22'
    Assert-Page (Send-Form '/submit' $organizer $organizerPage $fenced) 400 '完整填写围栏'
    $fenced.centerLon = '121.47'
    foreach ($bad in @('0', '2001', '1.5')) {
        $fenced.radius = $bad
        Assert-Page (Send-Form '/submit' $organizer $organizerPage $fenced) 400 '完整填写围栏'
    }
    $fenced.radius = '135'
    $fenced.centerLat = 'NaN'
    Assert-Page (Send-Form '/submit' $organizer $organizerPage $fenced) 400 '完整填写围栏'
    $fenced.centerLat = '31.22'
    Assert-Page (Send-Form '/submit' $organizer $organizerPage $fenced) 200 '半径 135 米'
    $pending = Get-Page '/admin' $admin
    Assert-Page $pending 200 '中心 31.22, 121.47'
    $fenceId = Find-Activity $pending $fenced.title
    Assert-Page (Send-Form '/review' $admin $pending @{activityId=$fenceId;decision='approve'}) 200 '审核结果已保存'
    $catalog = Get-Page '/' $student
    Assert-Page $catalog 200 '半径 135 米'
    if ($catalog.Content.Contains('121.47')) { throw 'Student catalog exposed the fence center.' }
    Write-Host 'PASS: fence settings, invalid inputs, review and student visibility.'
    $invalid = $draft.Clone()
    $invalid.eventEnd = $invalid.eventStart
    Assert-Page (Send-Form '/submit' $organizer $organizerPage $invalid) 400 '请检查报名和举办时段'
    $organizerPage = Send-Form '/submit' $organizer $organizerPage $draft
    Assert-Page $organizerPage 200 '活动已提交'
    Assert-Hidden (Get-Page '/' $student) $draft.title

    $adminPage = Get-Page '/admin' $admin
    $activity = Find-Activity $adminPage $draft.title
    Assert-Page (Get-Page "/detail?activityId=$activity" $guest) 404 '找不到已发布'
    Assert-Page (Get-Page '/calendar' $guest) 401 '请先登录'
    Assert-Page (Get-Page '/calendar?date=2026-02-30' $student) 400 '日期无效'
    Assert-Page (Get-Page '/calendar' $admin) 403 '无权'
    Assert-Page (Get-Page '/dashboard' $student) 403 '无权'
    Assert-Page (Send-Form '/register' $student (Get-Page '/' $student) @{ activityId = $activity }) 404 '找不到已发布的活动'
    Assert-Page (Send-Form '/review' $admin $adminPage @{ activityId = $activity; decision = 'approve' }) 200 '审核结果已保存'
    Assert-Page (Send-Form '/review' $admin $adminPage @{ activityId = $activity; decision = 'approve' }) 409 '已审核'
    Assert-Page (Get-Page '/' $student) 200 $draft.title
    $detail = Get-Page "/detail?activityId=$activity" $guest
    foreach ($value in '科技社','&lt;流程&gt;','须知 &lt;测试&gt;','campus5.jpg','登录后报名') {
        Assert-Page $detail 200 $value
    }
    $fenceDetail = Get-Page "/detail?activityId=$fenceId" $student
    Assert-Page $fenceDetail 200 '半径 135 米'
    if ($fenceDetail.Content.Contains('121.47')) { throw 'Public detail exposed center.' }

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
    $day = $draft.eventStart.Substring(0,10)
    Assert-Page (Get-Page "/calendar?date=$day" $student) 200 $draft.title
    Assert-Hidden (Get-Page "/calendar?date=$day" $otherStudent) $draft.title
    Assert-Page $page 200 '已报名'
    Assert-Page (Send-Form '/register' $student $page @{ activityId = $activity }) 409 '已经报名'
    Assert-Page (Send-Form '/register' $otherStudent (Get-Page '/' $otherStudent) @{ activityId = $activity }) 409 '名额已满'
    Assert-Page (Get-Page "/roster?activityId=$activity" $organizer) 200 '<td>demo-student</td>'
    Assert-Page (Get-Page "/roster?activityId=$activity" $student) 403 '无权'

    $page = Send-Form '/cancel' $student $page @{ activityId = $activity }
    Assert-Page $page 200 '报名已取消'
    Assert-Hidden (Get-Page "/calendar?date=$day" $student) $draft.title
    Assert-Page $page 200 '已取消'
    Assert-Page (Get-Page "/roster?activityId=$activity" $organizer) 200 '暂无有效报名'
    Assert-Page (Send-Form '/register' $otherStudent (Get-Page '/' $otherStudent) @{ activityId = $activity }) 200 '报名成功'
    Write-Host 'PASS: CSRF requirement, registration, duplicate and capacity checks, roster restriction, cancellation and seat reuse.'

    $catalog = Get-Page '/' $student
    Assert-Page $catalog 200 '加入候补'
    $seat = @{activityId=$activity}
    Assert-Page (Send-Form '/join' $student $catalog $seat) 200 '候补第 1 位'
    $waiting = Get-Page "/calendar?date=$day" $student
    Assert-Page $waiting 200 $draft.title
    Assert-Page $waiting 200 'chip amber'
    Assert-Page (Send-Form '/join' $student $catalog $seat) 409 '已在候补'
    Assert-Page (Send-Form '/leave' $student $catalog $seat) 200 '已退出候补'
    Assert-Hidden (Get-Page "/calendar?date=$day" $student) $draft.title
    Assert-Page (Send-Form '/join' $student $catalog $seat) 200 '已加入候补'
    Assert-Page (Send-Form '/cancel' $otherStudent (Get-Page '/' $otherStudent) $seat) 200 '报名已取消'
    Assert-Page (Get-Page '/registrations' $student) 200 '候补成功'
    Assert-Page (Send-Form '/register' $student $catalog @{activityId=$fenceId}) 409 '时间与已报名活动冲突'
    Assert-Page (Send-Form '/cancel' $student $catalog $seat) 200 '报名已取消'
    Assert-Page (Send-Form '/register' $otherStudent (Get-Page '/' $otherStudent) $seat) 200 '报名成功'
    $filtered = Get-Page ('/?q=' + [uri]::EscapeDataString('单席位') + '&category=' + [uri]::EscapeDataString('讲座')) $student
    Assert-Page $filtered 200 $draft.title
    Assert-Hidden $filtered $fenced.title
    Assert-Page (Get-Page ('/?category=' + [uri]::EscapeDataString('竞赛')) $student) 200 '校园创新创意挑战赛'
    Assert-Page (Get-Page '/?q=missing-event-92137' $student) 200 '没有符合条件'
    Write-Host 'PASS: HTTP waitlist, promotion, conflict and combined catalog filters.'

    $otherOwner = Open-Account 'demo-organizer2' '活动组织工作台'
    Assert-Page (Get-Page '/dashboard' $otherOwner) 200 '暂无已发布活动'
    Assert-Page (Get-Page '/dashboard' $organizer) 200 '近七日参与趋势'
    Assert-Page (Get-Page '/dashboard' $admin) 200 '活动分类占比'
    Write-Host 'PASS: published details, calendar isolation and queue changes, role-scoped dashboards.'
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

    $vote = @{activityId=$onsite;stars='4';comment='讲解清楚'}
    Assert-Page (Send-Form '/rate' $student $page $vote) 409 '活动结束后才能评价'
    Assert-Page (Get-Page "/export?activityId=$onsite" $otherOwner) 404 '未找到你管理的活动'
    Assert-Page (Get-Page "/export?activityId=$onsite" $student) 403 '无权'
    $settings = Get-Page '/management' $admin
    $cat = @{category='社团体验';operation='add'}
    Assert-Page (Send-Form '/category' $student $page $cat) 403 '无权'
    Assert-Page (Send-Form '/category' $admin $settings $cat) 200 '社团体验'
    Assert-Page (Send-Form '/category' $admin $settings $cat) 409 '名称已存在'
    Assert-Page (Get-Page '/organizer' $organizer) 200 '<option>社团体验</option>'
    $cat.operation = 'disable'
    Assert-Page (Send-Form '/category' $admin $settings $cat) 200 '管理设置已更新'
    $extra = $draft.Clone()
    $extra.category = $cat.category
    Assert-Page (Send-Form '/submit' $organizer $organizerPage $extra) 400 '有效的活动分类'
    $edit = @{activityId=$futureId;title='维护后的活动';description='更新后的介绍'}
    Assert-Page (Send-Form '/edit' $organizer $organizerPage $edit) 403 '无权'
    Assert-Page (Send-Form '/edit' $admin $settings $edit) 200 '活动信息已更新'
    Assert-Page (Get-Page '/' $student) 200 '维护后的活动'
    $target = [regex]::Match($settings.Content, "演示学生二</td>[^<]*<td>[^<]+</td><td>学生</td><td>正常</td><td>.*?name='userId' value='(\d+)'")
    if (!$target.Success) { throw 'Missing test account.' }
    $account = @{userId=$target.Groups[1].Value;operation='disable'}
    Assert-Page (Send-Form '/account' $admin $settings $account) 200 '管理设置已更新'
    Assert-Page (Get-Page '/registrations' $otherStudent) 401 '账号状态已改变'
    $account.operation = 'enable'
    Assert-Page (Send-Form '/account' $admin $settings $account) 200 '管理设置已更新'
    Assert-Page (Get-Page '/registrations' $otherStudent) 401 '请先登录'
    Write-Host 'PASS: account revocation, category lifecycle, edits and unauthorized exports.'

    Stop-TestServer $server
    $server = $null
    & java -cp $classpath edu.campus.activity.EnrollmentCheck $data past
    if ($LASTEXITCODE -ne 0) { throw 'Could not prepare an ended event for feedback.' }
    $server = Start-TestServer
    Wait-TestServer $server
    $otherStudent = Open-Account 'demo-student2' '演示学生二'
    $afterRestart = Get-Page '/registrations' $otherStudent
    Assert-Page (Get-Page '/' $otherStudent) 200 '半径 135 米'
    Assert-Page $afterRestart 200 $draft.title
    Assert-Page $afterRestart 200 '已报名'
    $student = Open-Account 'demo-student' '演示学生一'
    Assert-Page (Get-Page '/registrations' $student) 200 '已取消'
    Assert-Page (Get-Page '/registrations' $student) 200 '已签到 ·'
    $organizer = Open-Account 'demo-organizer' '活动组织工作台'
    Assert-Page (Get-Page $roster $organizer) 200 '已签到 1 / 1'
    Write-Host 'PASS: activity, registration states, check-in and attendance persist across a server restart.'
    $history = Get-Page '/registrations' $student
    $past = Find-Activity $history '=圆桌 & 问答'
    Assert-Page $history 200 '提交评价'
    $vote = @{activityId=$past;stars='4';comment='<b>内容清楚</b>'}
    Assert-Page (Send-Form '/rate' $otherStudent $afterRestart $vote) 403 '只有已签到'
    Assert-Page (Send-Form '/rate' $student $history $vote) 200 '已评价 · 4 星'
    Assert-Page (Send-Form '/rate' $student $history $vote) 409 '已评价此活动'
    $report = Get-Page "/roster?activityId=$past" $organizer
    Assert-Page $report 200 '平均 4.0 / 5'
    Assert-Page $report 200 '&lt;b&gt;内容清楚&lt;/b&gt;'
    $excel = Get-Page "/export?activityId=$past" $organizer
    if ($excel.StatusCode -ne 200 -or $excel.Headers['Content-Disposition'] -notmatch 'xlsx') { throw 'Expected workbook.' }
    $book = Join-Path $data 'roster.xlsx'
    [IO.File]::WriteAllBytes($book, $excel.Content)
    $zip = [IO.Compression.ZipFile]::OpenRead($book)
    try {
        foreach ($entry in $zip.Entries) {
            $reader = [IO.StreamReader]::new($entry.Open())
            try { $xml = [xml]$reader.ReadToEnd() } finally { $reader.Dispose() }
            if ($entry.FullName -eq 'xl/worksheets/sheet1.xml') { $sheet = $xml }
        }
        $rows = $sheet.worksheet.sheetData.row
        if ($rows.Count -ne 2 -or $rows[1].c[0].is.t.InnerText -ne '=圆桌 & 问答' -or
                $rows[1].c[4].is.t.InnerText -eq '未签到' -or $sheet.GetElementsByTagName('f').Count) {
            throw 'Invalid Excel attendance data or formula.'
        }
    } finally { $zip.Dispose() }
    Write-Host 'PASS: HTTP feedback access, duplicate protection, escaping, average and Excel text cells.'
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

& java -cp $classpath edu.campus.activity.CheckInCheck (Join-Path $data 'clock-db')
if ($LASTEXITCODE -ne 0) { throw 'Check-in boundary or concurrency test failed.' }
& java -cp $classpath edu.campus.activity.EnrollmentCheck (Join-Path $data 'enrollment-db')
if ($LASTEXITCODE -ne 0) { throw 'Waitlist, scheduling or rating test failed.' }
& (Join-Path $project 'tests/Test-Preview.ps1') -TomcatHome $tomcat -H2Jar $H2Jar

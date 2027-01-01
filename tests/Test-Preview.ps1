#Requires -Version 7.0
param([Parameter(Mandatory)] [string]$TomcatHome, [string]$H2Jar)

$ErrorActionPreference = 'Stop'
$project = Split-Path -Parent $PSScriptRoot
$tomcat = (Resolve-Path -LiteralPath $TomcatHome).Path
$data = Join-Path $project ('target/preview-check/' + [guid]::NewGuid().ToString('N'))
. (Join-Path $project 'scripts/Test-Server.ps1')
$server = $null
try {
    $server = Start-TestServer -Mode preview
    Wait-TestServer $server
    if (!$H2Jar) { $H2Jar = Join-Path $project 'target/dependencies/h2-2.4.240.jar' }
    $classes = Join-Path (Split-Path $data) ([guid]::NewGuid().ToString('N'))
    $classpath = @($classes, (Join-Path $project 'src/main/resources'), $H2Jar) -join [IO.Path]::PathSeparator
    & javac --release 17 -encoding UTF-8 -cp $classpath -sourcepath (Join-Path $project 'src/main/java') -d $classes (Join-Path $PSScriptRoot 'PreviewDataCheck.java')
    if ($LASTEXITCODE -ne 0) { throw 'Preview data test compilation failed.' }
    & java -cp $classpath edu.campus.activity.PreviewDataCheck
    if ($LASTEXITCODE -ne 0) { throw 'Preview data checks failed.' }
    $visitor = [Microsoft.PowerShell.Commands.WebRequestSession]::new()
    $other = [Microsoft.PowerShell.Commands.WebRequestSession]::new()
    $homePage = Get-Page '/home' $visitor
    Assert-Page $homePage 200 '只读预览'
    Assert-Page $homePage 200 'preview-switch'
    Assert-Page (Send-Form '/preview' $visitor $homePage @{role='student'}) 200 '近期活动'
    $catalog = Get-Page '/' $visitor
    if ($catalog.Content -match '校园定向 · 寻找春天|社团招新说明会') { throw 'Unpublished preview activity.' }
    if ($homePage.Headers['Permissions-Policy'] -notcontains 'geolocation=()' -or
        $homePage.Headers['Referrer-Policy'] -notcontains 'no-referrer') { throw 'Preview privacy headers missing.' }
    $missing = Invoke-WebRequest "$($server.Base)/missing" -SkipHttpErrorCheck -NoProxy
    Assert-Page $missing 404 '请求未完成'
    $form = Get-Page '/login' $visitor
    Assert-Page $form 200 '选择一个视角'
    if ($form.Content.Contains('name="password"')) { throw 'Password field in preview.' }
    Assert-Page (Send-Form '/preview' $visitor $form @{role='unknown'}) 400 '请选择预览角色'
    Assert-Page (Send-Form '/preview?next=calendar' $visitor $form @{role='student'}) 200 '活动日历'
    Assert-Page (Get-Page '/admin' $visitor) 403 '无权'
    Assert-Page (Send-Form '/preview' $visitor $form @{role='admin'}) 403 '表单已失效'
    $mine = Get-Page '/registrations' $visitor
    Assert-Page $mine 200 '现场签到体验课'
    foreach ($text in '候补第 2 位','候补成功','递补时与已报名活动时间冲突','已评价 · 5 星','活动已结束 · 未签到','预览不会请求定位') {
        Assert-Page $mine 200 $text
    }
    Assert-Page $mine 200 '按候补顺序为你补上名额'
    Assert-Page $mine 200 '查看当日日程'
    foreach ($path in '/register','/join','/leave','/cancel','/rate','/check-in','/login') {
        Assert-Page (Send-Form $path $visitor $mine @{activityId=1}) 403 '只读预览不支持'
    }
    $organizer = Send-Form '/preview' $visitor $mine @{role='organizer'}
    Assert-Page $organizer 200 '活动组织工作台'
    Assert-Page $organizer 200 "inert aria-disabled='true'"
    Assert-Page $organizer 200 '已驳回'
    Assert-Page $organizer 200 '待审核'
    $live = [regex]::Match($organizer.Content, "/roster\?activityId=(\d+)'>进行中").Groups[1].Value
    Assert-Page (Get-Page "/roster?activityId=$live" $visitor) 200 '已签到 14 / 18 · 未签到 4 · 到场率 77.8%'
    $id = [regex]::Match($organizer.Content, "/roster\?activityId=(\d+)'>最近结束").Groups[1].Value
    if (!$id) { throw 'No hosted preview activity.' }
    $roster = Get-Page "/roster?activityId=$id" $visitor
    Assert-Page $roster 200 '签到与报名名单'
    Assert-Page $roster 200 '已签到 18 / 20 · 未签到 2 · 到场率 90.0%'
    Assert-Page $roster 200 '平均 4.7 / 5 · 3 人评价'
    if ($roster.Content.Contains('/export?')) { throw 'Preview roster links to export.' }
    Assert-Page (Get-Page "/export?activityId=$id" $visitor) 403 '不支持导出'
    foreach ($path in '/submit','/open-checkin') {
        Assert-Page (Send-Form $path $visitor $roster @{activityId=$id}) 403 '只读预览不支持'
    }
    $admin = Send-Form '/preview' $visitor $roster @{role='admin'}
    Assert-Page $admin 200 '数据概览'
    Assert-Page $admin 200 '85.1%'
    Assert-Page $admin 200 '并发优化对比'
    Assert-Page (Get-Page '/admin' $visitor) 200 '校园定向 · 寻找春天'
    Assert-Page (Get-Page '/experiments' $visitor) 200 '电子围栏模拟器'
    Assert-Page (Get-Page '/api/geofence?radius=100&distance=60&accuracy=20' $visitor) 200 '"ALLOW"'
    Assert-Page (Get-Page '/admin' $other) 401 '请先登录'
    foreach ($path in '/account','/category','/review','/edit','/unknown') {
        Assert-Page (Send-Form $path $visitor $admin @{activityId=$id}) 403 '只读预览不支持'
    }
    Assert-Page (Send-Form '/logout' $visitor $admin @{}) 200 '角色预览'
    Assert-Page (Get-Page '/admin' $visitor) 401 '请先登录'
    if (Get-ChildItem -LiteralPath $data -Force) { throw 'Preview wrote to the data directory.' }
    Write-Host 'PASS: three preview roles, isolated sessions, read-only routes, export denial, lab, memory-only data.'
} finally {
    Stop-TestServer $server
}

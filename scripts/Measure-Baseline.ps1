#Requires -Version 7.4
param([Parameter(Mandatory)] [string]$Results)

$ErrorActionPreference = 'Stop'
$requests = Import-Csv (Join-Path $Results 'requests.csv')
$seats = Import-Csv (Join-Path $Results 'seats.csv')
$access = Import-Csv (Join-Path $Results 'permissions.csv')
$state = Import-Csv (Join-Path $Results 'state.csv')
$summary = foreach ($id in 201..204) {
    $rows = @($requests | Where-Object activity -eq $id)
    $db = $seats | Where-Object activity -eq $id
    $ok = @($rows | Where-Object result -eq 'success')
    $full = @($rows | Where-Object result -eq 'full').Count
    $duplicate = @($rows | Where-Object result -eq 'duplicate').Count
    $expected = if ($id -eq 204) { 1 } else { 20 }
    $times = @($rows | ForEach-Object { [double]$_.latency_ms } | Sort-Object)
    $namesMatch = ($ok.student | Sort-Object) -join ' ' -eq $db.students
    $valid = $rows.Count -eq 50 -and $ok.Count -eq $expected -and $namesMatch -and
        $db.initial -eq '0' -and $db.capacity -eq '20' -and $db.registered -eq "$expected" -and
        $db.duplicates -eq '0' -and $(if ($id -eq 204) { $duplicate -eq 49 } else { $full -eq 30 })
    [pscustomobject]@{
        activity = $id; success = $ok.Count; full = $full; duplicate = $duplicate
        timeout = @($rows | Where-Object result -eq 'timeout').Count
        server_error = @($rows | Where-Object result -eq 'server_error').Count
        other = @($rows | Where-Object result -in @('unexpected','io_error')).Count
        p50_ms = $times[[math]::Ceiling($times.Count * 0.50) - 1]
        p95_ms = $times[[math]::Ceiling($times.Count * 0.95) - 1]
        max_ms = $times[-1]; db_count = $db.registered; same_students = $namesMatch; pass = $valid
    }
}
$summary | Export-Csv (Join-Path $Results 'summary.csv') -NoTypeInformation -UseQuotes AsNeeded
$summary | Format-Table -AutoSize
$failures = foreach ($id in 301..309) {
    $http = $access | Where-Object activity -eq $id
    $db = $state | Where-Object activity -eq $id
    if (!$http -or !$db -or $http.expected -ne $http.http -or $http.matched -ne 'True' -or
        $db.registration_unchanged -ne 'true' -or $db.window_unchanged -ne 'true' -or
        $db.attendance_correct -ne 'true') { $id }
}
if ($failures) { throw "Permission cases failed: $failures" }
Write-Host 'PASS: 9 permission cases, including before/after database checks.'
if ($summary | Where-Object { !$_.pass }) { throw 'Registration load criteria not met. See raw CSV files.' }
Write-Host 'PASS: three 50-for-20 rounds and same-account concurrency. HTTP winners match database rows.'

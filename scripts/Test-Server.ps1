# Shared by the release and experiment runners. Both supply an isolated data directory.
function Start-TestServer([ValidateSet('local', 'preview')] [string]$Mode = 'local') {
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
    $info.Environment['CAMPUS_MODE'] = $Mode
    if ($Mode -eq 'preview') {
        $null = $info.Environment.Remove('CAMPUS_DEMO_PASSWORD')
    } else {
        $info.Environment['CAMPUS_DEMO_PASSWORD'] = $demoPassword
    }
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
    # First launch includes compilation and generating the demo account password hashes.
    $deadline = [datetime]::UtcNow.AddSeconds(120)
    while ([datetime]::UtcNow -lt $deadline -and !$Server.Process.HasExited) {
        try {
            $page = Invoke-WebRequest -Uri "$($Server.Base)/app/" -NoProxy -TimeoutSec 2 -SkipHttpErrorCheck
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

#Requires -Version 7.0
$ErrorActionPreference = 'Stop'
$root = Join-Path (Split-Path -Parent $PSScriptRoot) 'src/main/java/edu/campus/activity'
$allowed = @{
    controller = @('model', 'view', 'service', 'security')
    view = @('model')
    service = @('model', 'repository', 'security')
    repository = @('model', 'security')
    model = @()
    security = @()
}
foreach ($layer in $allowed.Keys) {
    $files = @(Get-ChildItem -LiteralPath (Join-Path $root $layer) -Filter '*.java' -File)
    if (!$files) { throw "Missing layer $layer" }
    foreach ($file in $files) {
        $code = Get-Content -LiteralPath $file.FullName -Raw
        if (!$code.StartsWith("package edu.campus.activity.$layer;")) { throw "Wrong package in $file" }
        foreach ($ref in [regex]::Matches($code, 'edu\.campus\.activity\.(\w+)\.')) {
            $dependency = $ref.Groups[1].Value
            if ($dependency -ne $layer -and $allowed[$layer] -notcontains $dependency) {
                throw "$file references forbidden package $dependency"
            }
        }
        if ($layer -ne 'repository' -and $code -cmatch 'org\.h2\.|java\.sql\.(?!SQLException\b)|\.prepareStatement\(') {
            throw "JDBC dependency outside repository in $file"
        }
        if ($layer -ne 'controller' -and $code -match 'jakarta\.servlet\.') {
            throw "Servlet dependency outside controller in $file"
        }
    }
}
Write-Host 'PASS: MVC package dependencies, JDBC access and servlet imports.'

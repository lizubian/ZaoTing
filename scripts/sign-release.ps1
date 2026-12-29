# Windows only. Sign an existing Android CI candidate without running Gradle.
[CmdletBinding()]
param(
    [Parameter(Mandatory)]
    [ValidatePattern('^v[0-9]+\.[0-9]+\.[0-9]+$')]
    [string]$Tag
)

$ErrorActionPreference = 'Stop'
if ($env:GITHUB_ACTIONS) { throw 'This command must run on the local signing machine.' }
$root = Split-Path -Parent $PSScriptRoot
$keys = Join-Path $env:USERPROFILE '.android\zaoting-release'
$keystore = Join-Path $keys 'zaoting.p12'
$passwordFile = Join-Path $keys 'password.dpapi'
if (!(Test-Path -LiteralPath $keystore) -or !(Test-Path -LiteralPath $passwordFile)) {
    throw 'Missing original release key or DPAPI credentials. Do not create a replacement.'
}
$oldJava = $env:JAVA_HOME
$oldSdk = $env:ANDROID_HOME
$work = Join-Path $root ('.local\sign-' + [guid]::NewGuid().ToString('N'))
$driver = Join-Path $PSScriptRoot 'release.py'
Push-Location $root
try {
    if (Test-Path -LiteralPath '.local\jdk\bin\java.exe') {
        $env:JAVA_HOME = Join-Path $root '.local\jdk'
    }
    if (!$env:ANDROID_HOME) { $env:ANDROID_HOME = Join-Path $env:LOCALAPPDATA 'Android\Sdk' }
    $signer = Join-Path $env:ANDROID_HOME 'build-tools\35.0.0\apksigner.bat'
    if (!(Test-Path -LiteralPath $signer)) { throw 'Install Android SDK Build-Tools 35.0.0.' }
    New-Item -ItemType Directory -Path $work -Force | Out-Null
    & py -3 -I $driver download $Tag $work
    if ($LASTEXITCODE) { throw 'CI verification failed. Nothing signed.' }

    $unsigned = Join-Path $work 'app-release-unsigned.apk'
    $signed = Join-Path $work ("ZaoTing-" + $Tag.Substring(1) + ".apk")
    try {
        $secret = Get-Content -LiteralPath $passwordFile | ConvertTo-SecureString
        $env:ZAOTING_SIGN_ONLY = [System.Net.NetworkCredential]::new('', $secret).Password
        & $signer sign --ks $keystore --ks-key-alias zaoting --ks-pass env:ZAOTING_SIGN_ONLY --v1-signing-enabled false --v2-signing-enabled true --v3-signing-enabled true --v4-signing-enabled false --out $signed $unsigned
        if ($LASTEXITCODE) { throw 'Local signing failed.' }
    } finally {
        $env:ZAOTING_SIGN_ONLY = $null
        if ($secret) { $secret.Dispose() }
    }

    & py -3 -I $driver submit $Tag $work
    if ($LASTEXITCODE) { throw 'Submission failed. Check the draft before retrying.' }
    New-Item -ItemType Directory -Force -Path 'dist' | Out-Null
    Copy-Item -LiteralPath $signed -Destination 'dist'
} finally {
    $env:JAVA_HOME = $oldJava
    $env:ANDROID_HOME = $oldSdk
    if (Test-Path -LiteralPath $work) {
        foreach ($name in @('app-release-unsigned.apk', 'run-id', ("ZaoTing-" + $Tag.Substring(1) + ".apk"))) {
            $item = Join-Path $work $name
            if (Test-Path -LiteralPath $item) { Remove-Item -LiteralPath $item -Force }
        }
        if (!(Get-ChildItem -LiteralPath $work -Force)) { Remove-Item -LiteralPath $work }
    }
    Pop-Location
}

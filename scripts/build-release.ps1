# Windows only. Keep all private signing material outside the source tree.
[CmdletBinding()]
param([switch]$CreateKey)
$ErrorActionPreference = 'Stop'
$root = Split-Path -Parent $PSScriptRoot
$keys = Join-Path $env:USERPROFILE '.android\zaoting-release'
$keystore = Join-Path $keys 'zaoting.p12'
$passwordFile = Join-Path $keys 'password.dpapi'
$oldJava = $env:JAVA_HOME
$oldKey = $env:ZAOTING_KEYSTORE
$oldPassword = $env:ZAOTING_KEY_PASSWORD
Push-Location $root
try {
    if (Test-Path -LiteralPath '.local\jdk\bin\java.exe') {
        $env:JAVA_HOME = Join-Path $root '.local\jdk'
    }
    if (-not $env:JAVA_HOME) { throw 'Set JAVA_HOME to JDK 17 or 21.' }
    $keytool = Join-Path $env:JAVA_HOME 'bin\keytool.exe'
    if (-not (Test-Path -LiteralPath $keytool)) { throw 'JDK keytool not found.' }
    if (-not (Test-Path -LiteralPath $keystore)) {
        if (-not $CreateKey) { throw 'Missing release key. Restore it or pass -CreateKey for a new application.' }
        if (Test-Path -LiteralPath $passwordFile) { throw 'A previous password file exists. Restore the original keystore.' }
        New-Item -ItemType Directory -Force -Path $keys | Out-Null
        $bytes = New-Object byte[] 36
        $random = [System.Security.Cryptography.RandomNumberGenerator]::Create()
        try { $random.GetBytes($bytes) } finally { $random.Dispose() }
        $env:ZAOTING_KEY_PASSWORD = [Convert]::ToBase64String($bytes)
        $secret = ConvertTo-SecureString -String $env:ZAOTING_KEY_PASSWORD -AsPlainText -Force
        $secret | ConvertFrom-SecureString | Set-Content -LiteralPath $passwordFile -Encoding ASCII
        & $keytool -genkeypair -keystore $keystore -storetype PKCS12 -alias zaoting -keyalg RSA -keysize 3072 -validity 12000 -dname 'CN=ZaoTing Open Source' -storepass:env ZAOTING_KEY_PASSWORD -keypass:env ZAOTING_KEY_PASSWORD
        if ($LASTEXITCODE -ne 0) { throw 'Key creation failed.' }
    } else {
        $secret = Get-Content -LiteralPath $passwordFile | ConvertTo-SecureString
        $env:ZAOTING_KEY_PASSWORD = [System.Net.NetworkCredential]::new('', $secret).Password
    }
    $env:ZAOTING_KEYSTORE = $keystore
    & .\gradlew.bat --console=plain testDebugUnitTest lintDebug assembleRelease
    if ($LASTEXITCODE -ne 0) { throw 'Build failed.' }
    New-Item -ItemType Directory -Path 'dist' -Force | Out-Null
    $version = (Get-Content 'app\build\outputs\apk\release\output-metadata.json' -Raw | ConvertFrom-Json).elements[0].versionName
    if ($version -notmatch '^\d+\.\d+\.\d+$') { throw 'Invalid release version' }
    $apk = "dist\ZaoTing-$version.apk"
    Copy-Item -LiteralPath 'app\build\outputs\apk\release\app-release.apk' -Destination $apk
    Get-FileHash -LiteralPath $apk -Algorithm SHA256
} finally {
    $env:JAVA_HOME = $oldJava
    $env:ZAOTING_KEYSTORE = $oldKey
    $env:ZAOTING_KEY_PASSWORD = $oldPassword
    Pop-Location
}

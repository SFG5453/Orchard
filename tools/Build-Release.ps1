param([string]$ProjectDirectory, [switch]$SkipTests)
$ErrorActionPreference = 'Stop'
$repository = Split-Path -Parent $PSScriptRoot
if (-not $ProjectDirectory) {
    $complete = Join-Path $repository '.build-tools\upstream-beta12\mobile\android'
    $ProjectDirectory = if (Test-Path -LiteralPath $complete) { $complete } else { Join-Path $repository 'mobile\android' }
}
$ProjectDirectory = [IO.Path]::GetFullPath($ProjectDirectory)
if (-not (Test-Path -LiteralPath (Join-Path $ProjectDirectory 'gradlew.bat'))) { throw 'Android project not found.' }
if (-not $env:ANDROID_HOME) { $env:ANDROID_HOME = Join-Path $env:LOCALAPPDATA 'Android\Sdk' }
if (-not (Test-Path -LiteralPath (Join-Path $env:ANDROID_HOME 'platforms'))) { throw 'Set ANDROID_HOME to the Android SDK directory.' }
$cargoBin = if ($env:CARGO_HOME) { Join-Path $env:CARGO_HOME 'bin' } else { Join-Path $env:USERPROFILE '.cargo\bin' }
$env:Path = "$cargoBin;$env:ANDROID_HOME\platform-tools;$env:Path"
$properties = Join-Path $ProjectDirectory 'local\release-signing.properties'
if (-not (Test-Path -LiteralPath $properties)) {
    $keyDirectory = Join-Path $ProjectDirectory 'local\release-signing'
    New-Item -ItemType Directory -Force $keyDirectory | Out-Null
    $key = Join-Path $keyDirectory 'orchard-enhanced.jks'
    if (Test-Path -LiteralPath $key) { throw 'Signing key already exists. Restore its release-signing.properties file.' }
    $random = [Security.Cryptography.RandomNumberGenerator]::Create()
    $bytes = New-Object byte[] 32
    try { $random.GetBytes($bytes) } finally { $random.Dispose() }
    $password = [Convert]::ToBase64String($bytes)
    $previousPassword = $env:ORCHARD_RELEASE_PASSWORD
    $env:ORCHARD_RELEASE_PASSWORD = $password
    $keytool = if ($env:JAVA_HOME -and (Test-Path -LiteralPath "$env:JAVA_HOME\bin\keytool.exe")) { "$env:JAVA_HOME\bin\keytool.exe" } else { 'keytool.exe' }
    try {
        & $keytool -genkeypair -keystore $key -storetype JKS -alias orchard-enhanced -keyalg RSA -keysize 3072 -validity 10000 -dname 'CN=Orchard Enhanced, O=Local Android build' -storepass:env ORCHARD_RELEASE_PASSWORD -keypass:env ORCHARD_RELEASE_PASSWORD -noprompt
        if ($LASTEXITCODE -ne 0) { throw 'Could not generate the release signing key.' }
    } finally { $env:ORCHARD_RELEASE_PASSWORD = $previousPassword }
    @("storeFile=$($key.Replace('\','/'))", "storePassword=$password", 'keyAlias=orchard-enhanced', "keyPassword=$password") | Set-Content -LiteralPath $properties -Encoding ASCII
}
Push-Location -LiteralPath $ProjectDirectory
try {
    $tasks = if ($SkipTests) { @('app:assembleRelease') } else { @('app:testDebugUnitTest', 'app:assembleRelease') }
    & .\gradlew.bat @tasks
    if ($LASTEXITCODE -ne 0) { throw 'Release build failed. See the Gradle output.' }
    Write-Host (Join-Path $ProjectDirectory 'app\build\outputs\apk\release\app-release.apk')
    Write-Host 'Keep your signing key and release-signing.properties for future app updates.'
} finally { Pop-Location }

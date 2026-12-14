# Requiere un JDK y Android SDK con la plataforma 36 y Build Tools 36.0.0.
param([string]$OutputDirectory)
$ErrorActionPreference = 'Stop'
$project = $PSScriptRoot
$root = Split-Path -Parent $project
$output = if ($OutputDirectory) { [IO.Path]::GetFullPath($OutputDirectory) } else { Join-Path $root '.android-sms' }
$sdk = $env:ANDROID_HOME
if (!$sdk) { throw 'Configura ANDROID_HOME con la ruta al SDK de Android.' }
$tools = Join-Path $sdk 'build-tools/36.0.0'
$platform = Join-Path $sdk 'platforms/android-36/android.jar'
if (!(Test-Path -LiteralPath $platform)) { throw 'Falta la plataforma Android 36.' }

function Invoke-Tool($File, [string[]]$Arguments) {
    & $File @Arguments
    if ($LASTEXITCODE -ne 0) { throw "Falló $File con código $LASTEXITCODE." }
}

$classes = Join-Path $output 'classes'
$dex = Join-Path $output 'dex'
$jar = Join-Path $output 'classes.jar'
$unsigned = Join-Path $output 'unsigned.apk'
$aligned = Join-Path $output 'aligned.apk'
$apk = Join-Path $output 'amigo-secreto-sms.apk'
$key = Join-Path $output 'debug.keystore'
$source = Join-Path $project 'src/cl/amigosecreto/smsgateway/GatewayActivity.java'
[IO.Directory]::CreateDirectory($classes) | Out-Null
[IO.Directory]::CreateDirectory($dex) | Out-Null
Invoke-Tool javac @('--release', '8', '-encoding', 'UTF-8', '-classpath', $platform, '-d', $classes, $source)
Invoke-Tool jar @('cf', $jar, '-C', $classes, '.')
Invoke-Tool (Join-Path $tools 'd8.bat') @('--release', '--lib', $platform, '--min-api', '26', '--output', $dex, $jar)
Invoke-Tool (Join-Path $tools 'aapt2.exe') @('link', '-o', $unsigned, '-I', $platform, '--manifest', (Join-Path $project 'AndroidManifest.xml'))
Invoke-Tool jar @('uf', $unsigned, '-C', $dex, 'classes.dex')
Invoke-Tool (Join-Path $tools 'zipalign.exe') @('-f', '4', $unsigned, $aligned)
if (!(Test-Path -LiteralPath $key)) {
    Invoke-Tool keytool @('-genkeypair', '-keystore', $key, '-storepass', 'android', '-keypass', 'android',
        '-alias', 'androiddebugkey', '-dname', 'CN=Android Debug,O=Android,C=US', '-keyalg', 'RSA',
        '-keysize', '2048', '-validity', '10000')
}
Invoke-Tool (Join-Path $tools 'apksigner.bat') @('sign', '--ks', $key, '--ks-pass', 'pass:android', '--out', $apk, $aligned)
Invoke-Tool (Join-Path $tools 'apksigner.bat') @('verify', $apk)
Write-Output $apk

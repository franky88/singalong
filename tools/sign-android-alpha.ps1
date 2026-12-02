param(
    [string]$InputApk = 'app/build/outputs/apk/release/app-release-unsigned.apk',
    [string]$OutputApk = 'artifacts/SingAlong-0.19.0-alpha.1.apk',
    [switch]$InitializeKey
)

$ErrorActionPreference = 'Stop'
Set-StrictMode -Version Latest
$projectRoot = Split-Path -Parent $PSScriptRoot
if (![IO.Path]::IsPathRooted($InputApk)) { $InputApk = Join-Path $projectRoot $InputApk }
if (![IO.Path]::IsPathRooted($OutputApk)) { $OutputApk = Join-Path $projectRoot $OutputApk }
$sdkPath = if ($env:ANDROID_HOME) { $env:ANDROID_HOME } else { Join-Path $env:LOCALAPPDATA 'Android/Sdk' }
$buildTools = Join-Path $sdkPath 'build-tools/35.0.0'
$keytool = Join-Path $env:JAVA_HOME 'bin/keytool.exe'
$signer = Join-Path $buildTools 'apksigner.bat'
$zipalign = Join-Path $buildTools 'zipalign.exe'
$signingDirectory = Join-Path $projectRoot 'work/signing'
$keystore = Join-Path $signingDirectory 'singalong-alpha.p12'
$passwordFile = Join-Path $signingDirectory 'password.dpapi'
$alias = 'singalong-alpha'

foreach ($requiredPath in @($InputApk, $keytool, $signer, $zipalign)) {
    if (!(Test-Path -LiteralPath $requiredPath -PathType Leaf)) { throw "Missing required file: $requiredPath" }
}
if ([IO.Path]::GetFullPath($InputApk) -eq [IO.Path]::GetFullPath($OutputApk)) {
    throw 'The signed output must be separate from the input APK.'
}
if (Test-Path -LiteralPath $OutputApk) { throw "Output already exists; choose a new output path: $OutputApk" }

if ($InitializeKey) {
    if ((Test-Path -LiteralPath $keystore) -or (Test-Path -LiteralPath $passwordFile)) {
        throw 'Signing material already exists. Reuse it without -InitializeKey; never replace an established identity.'
    }
    New-Item -ItemType Directory -Force -Path $signingDirectory | Out-Null
    # Limit signing material to the current Windows user, including newly created files.
    $identity = [Security.Principal.WindowsIdentity]::GetCurrent()
    $acl = [Security.AccessControl.DirectorySecurity]::new()
    $acl.SetOwner($identity.User)
    $acl.SetAccessRuleProtection($true, $false)
    $rule = [Security.AccessControl.FileSystemAccessRule]::new(
        $identity.User, 'FullControl', 'ContainerInherit,ObjectInherit', 'None', 'Allow')
    $acl.AddAccessRule($rule)
    Set-Acl -LiteralPath $signingDirectory -AclObject $acl
    $randomBytes = New-Object byte[] 48
    $random = [Security.Cryptography.RandomNumberGenerator]::Create()
    try { $random.GetBytes($randomBytes) } finally { $random.Dispose() }
    $generatedPassword = [Convert]::ToBase64String($randomBytes)
    $securePassword = ConvertTo-SecureString -String $generatedPassword -AsPlainText -Force
    # Windows DPAPI protects this value for this Windows user on this machine.
    ConvertFrom-SecureString -SecureString $securePassword | Set-Content -LiteralPath $passwordFile -Encoding ascii
    $generatedPassword = $null
} else {
    if (!(Test-Path -LiteralPath $keystore) -or !(Test-Path -LiteralPath $passwordFile)) {
        throw 'No alpha signing identity exists. Run once with -InitializeKey, then preserve work/signing.'
    }
    $securePassword = (Get-Content -LiteralPath $passwordFile -Raw).Trim() | ConvertTo-SecureString
}

$oldPath = $env:Path
$previousPassword = [Environment]::GetEnvironmentVariable('SINGALONG_ALPHA_SIGNING_PASSWORD', 'Process')
$passwordPointer = [Runtime.InteropServices.Marshal]::SecureStringToBSTR($securePassword)
$alignedApk = Join-Path ([IO.Path]::GetTempPath()) ("singalong-aligned-$([Guid]::NewGuid()).apk")
try {
    $env:Path = "$(Join-Path $env:JAVA_HOME 'bin');$oldPath"
    $env:SINGALONG_ALPHA_SIGNING_PASSWORD = [Runtime.InteropServices.Marshal]::PtrToStringBSTR($passwordPointer)
    if ($InitializeKey) {
        & $keytool -genkeypair -keystore $keystore -storetype PKCS12 -alias $alias `
            -keyalg RSA -keysize 3072 -sigalg SHA256withRSA -validity 10000 `
            -dname 'CN=SingAlong Alpha, OU=Development, O=SingAlong' `
            -storepass:env SINGALONG_ALPHA_SIGNING_PASSWORD -keypass:env SINGALONG_ALPHA_SIGNING_PASSWORD
        if ($LASTEXITCODE -ne 0) { throw 'Key generation failed. Preserve the signing directory for inspection.' }
    }
    New-Item -ItemType Directory -Force -Path (Split-Path -Parent $OutputApk) | Out-Null
    & $zipalign -P 16 4 $InputApk $alignedApk
    if ($LASTEXITCODE -ne 0) { throw 'APK alignment failed.' }
    & $signer sign --ks $keystore --ks-type PKCS12 --ks-key-alias $alias `
        --ks-pass env:SINGALONG_ALPHA_SIGNING_PASSWORD --key-pass env:SINGALONG_ALPHA_SIGNING_PASSWORD `
        --v1-signing-enabled false --v2-signing-enabled true --v3-signing-enabled true `
        --v4-signing-enabled false --debuggable-apk-permitted false --out $OutputApk $alignedApk
    if ($LASTEXITCODE -ne 0) { throw 'APK signing failed.' }
    & $signer verify --verbose --print-certs $OutputApk
    if ($LASTEXITCODE -ne 0) { throw 'Signed APK verification failed.' }
    & $zipalign -c -P 16 4 $OutputApk
    if ($LASTEXITCODE -ne 0) { throw 'Signed APK alignment verification failed.' }
    $hash = (Get-FileHash -LiteralPath $OutputApk -Algorithm SHA256).Hash.ToLowerInvariant()
    "$hash  $([IO.Path]::GetFileName($OutputApk))" | Set-Content -LiteralPath "$OutputApk.sha256" -Encoding ascii
    Write-Output "Signed APK: $OutputApk"
    Write-Output "SHA-256: $hash"
} finally {
    [Runtime.InteropServices.Marshal]::ZeroFreeBSTR($passwordPointer)
    [Environment]::SetEnvironmentVariable('SINGALONG_ALPHA_SIGNING_PASSWORD', $previousPassword, 'Process')
    $env:Path = $oldPath
    $securePassword.Dispose()
    if (Test-Path -LiteralPath $alignedApk) { Remove-Item -LiteralPath $alignedApk }
}

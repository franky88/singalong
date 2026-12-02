param([Parameter(Mandatory = $true)][string]$Destination)

$ErrorActionPreference = 'Stop'
$projectRoot = Split-Path -Parent $PSScriptRoot
$source = Join-Path $projectRoot 'work/signing/singalong-alpha.p12'
$credentials = Join-Path $projectRoot 'work/signing/password.dpapi'
$keytool = Join-Path $env:JAVA_HOME 'bin/keytool.exe'
if (Test-Path -LiteralPath $Destination) { throw 'Choose a new backup file; an existing backup is never overwritten.' }
foreach ($required in @($source, $credentials, $keytool)) {
    if (!(Test-Path -LiteralPath $required -PathType Leaf)) { throw "Missing file: $required" }
}
$sourceSecret = (Get-Content -LiteralPath $credentials -Raw).Trim() | ConvertTo-SecureString
$destinationSecret = Read-Host 'Choose a backup passphrase (save it in your password manager)' -AsSecureString
$confirmation = Read-Host 'Repeat the backup passphrase' -AsSecureString
$sourcePointer = [Runtime.InteropServices.Marshal]::SecureStringToBSTR($sourceSecret)
$destinationPointer = [Runtime.InteropServices.Marshal]::SecureStringToBSTR($destinationSecret)
$confirmationPointer = [Runtime.InteropServices.Marshal]::SecureStringToBSTR($confirmation)
$oldSource = [Environment]::GetEnvironmentVariable('SINGALONG_BACKUP_SOURCE_PASSWORD', 'Process')
$oldDestination = [Environment]::GetEnvironmentVariable('SINGALONG_BACKUP_DESTINATION_PASSWORD', 'Process')
try {
    $destinationPassword = [Runtime.InteropServices.Marshal]::PtrToStringBSTR($destinationPointer)
    if ($destinationPassword.Length -lt 12) { throw 'Use a passphrase of at least 12 characters.' }
    if ($destinationPassword -cne [Runtime.InteropServices.Marshal]::PtrToStringBSTR($confirmationPointer)) {
        throw 'Passphrases did not match.'
    }
    $env:SINGALONG_BACKUP_SOURCE_PASSWORD = [Runtime.InteropServices.Marshal]::PtrToStringBSTR($sourcePointer)
    $env:SINGALONG_BACKUP_DESTINATION_PASSWORD = $destinationPassword
    & $keytool -importkeystore -noprompt -srckeystore $source -srcstoretype PKCS12 -srcalias singalong-alpha `
        -srcstorepass:env SINGALONG_BACKUP_SOURCE_PASSWORD -srckeypass:env SINGALONG_BACKUP_SOURCE_PASSWORD `
        -destkeystore $Destination -deststoretype PKCS12 -destalias singalong-alpha `
        -deststorepass:env SINGALONG_BACKUP_DESTINATION_PASSWORD -destkeypass:env SINGALONG_BACKUP_DESTINATION_PASSWORD
    if ($LASTEXITCODE -ne 0) { throw 'Key backup failed.' }
    & $keytool -list -keystore $Destination -storetype PKCS12 -alias singalong-alpha `
        -storepass:env SINGALONG_BACKUP_DESTINATION_PASSWORD
    if ($LASTEXITCODE -ne 0) { throw 'Backup verification failed.' }
    Write-Output "Encrypted signing-key backup: $Destination"
} finally {
    foreach ($pointer in @($sourcePointer, $destinationPointer, $confirmationPointer)) {
        [Runtime.InteropServices.Marshal]::ZeroFreeBSTR($pointer)
    }
    $destinationPassword = $null
    [Environment]::SetEnvironmentVariable('SINGALONG_BACKUP_SOURCE_PASSWORD', $oldSource, 'Process')
    [Environment]::SetEnvironmentVariable('SINGALONG_BACKUP_DESTINATION_PASSWORD', $oldDestination, 'Process')
    $sourceSecret.Dispose(); $destinationSecret.Dispose(); $confirmation.Dispose()
}

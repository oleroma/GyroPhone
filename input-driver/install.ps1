<#
  Installs (or updates) the GyroPhone input driver (virtual mouse and keyboard) on this PC. Run install.cmd; it asks for admin once.

  1. Makes this PC's own signing certificate, once: "GyroPhone pad driver (this PC only)", kept in
     the computer's certificate store with a private key that can't be exported, valid 10 years.
     The pad driver (driver/) uses the same one: whichever is installed first makes it.
  2. Trusts that certificate on this PC only (Trusted Root and Trusted Publishers), so Windows
     installs the driver without asking. No other PC trusts it.
  3. Signs this driver package with it: a copy in %ProgramFiles%\GyroPhone\input-driver.
  4. Creates the "GyroPhone virtual mouse and keyboard" device (Root\GyroPhoneInput) if it isn't there yet and puts
     the driver on it.
  5. Lets only the Windows user who ran install.cmd (besides System and administrators) open the device: what
     it sends reaches elevated windows and the UAC prompt, so other users' programs must not drive it.

  Test signing stays off: Windows checks the code signature of kernel drivers only, and this one runs
  in user mode (UMDF) on Windows' own Virtual HID Framework. uninstall.cmd undoes all of it.
#>
param(
    # The user who ran install.cmd, found before the admin prompt (whose account may be another one).
    [string]$UserSid = ''
)
$ErrorActionPreference = 'Stop'
. (Join-Path $PSScriptRoot 'common.ps1')
if (-not $UserSid) { $UserSid = [Security.Principal.WindowsIdentity]::GetCurrent().User.Value }
Assert-Admin -Script $PSCommandPath -Arguments @('-UserSid', $UserSid)

try {
    $source = $PSScriptRoot
    foreach ($f in 'GyroPhoneInput.inf', 'GyroPhoneInput.dll', 'GyroPhoneInput.cat') {
        if (-not (Test-Path (Join-Path $source $f))) { throw "$f is missing next to install.ps1." }
    }

    # 1. This PC's certificate.
    $cert = Get-GpCertificates -Store 'My' | Where-Object { $_.HasPrivateKey -and $_.NotAfter -gt (Get-Date).AddDays(30) } |
        Sort-Object NotAfter -Descending | Select-Object -First 1
    if ($cert) {
        Write-Step "Using this PC's signing certificate ($($cert.Thumbprint))."
    } else {
        Write-Step 'Making a signing certificate for this PC...'
        $cert = New-SelfSignedCertificate -Type CodeSigningCert -Subject $GpSubject `
            -FriendlyName 'GyroPhone pad driver (this PC only)' `
            -CertStoreLocation 'Cert:\LocalMachine\My' -KeyExportPolicy NonExportable `
            -KeyAlgorithm RSA -KeyLength 3072 -HashAlgorithm SHA256 -NotAfter (Get-Date).AddYears(10) `
            -TextExtension @('2.5.29.19={critical}{text}ca=0')
        Write-Step "  made $($cert.Thumbprint)"
    }

    # 2. Trust it on this PC (public part only).
    $public = New-Object Security.Cryptography.X509Certificates.X509Certificate2(, $cert.RawData)
    foreach ($store in 'Root', 'TrustedPublisher') {
        if (-not (Test-Path "Cert:\LocalMachine\$store\$($cert.Thumbprint)")) {
            $to = New-Object Security.Cryptography.X509Certificates.X509Store($store, 'LocalMachine')
            $to.Open('ReadWrite')
            try { $to.Add($public) } finally { $to.Close() }
            Write-Step "Trusted it in $store."
        }
    }

    # 3. Sign a copy of the package.
    if (Test-Path $GpStage) { Remove-Item $GpStage -Recurse -Force }
    New-Item -ItemType Directory -Path $GpStage -Force | Out-Null
    foreach ($f in 'GyroPhoneInput.inf', 'GyroPhoneInput.dll', 'GyroPhoneInput.cat', 'VERSION.txt') {
        $p = Join-Path $source $f
        if (Test-Path $p) { Copy-Item $p $GpStage }
    }
    $cat = Join-Path $GpStage 'GyroPhoneInput.cat'
    Write-Step 'Signing the driver package...'
    $signed = $false
    try {
        $r = Set-AuthenticodeSignature -FilePath $cat -Certificate $cert -HashAlgorithm SHA256
        $signed = $r.Status -eq 'Valid'
        if (-not $signed) { Write-Step "  PowerShell signing gave '$($r.Status)': $($r.StatusMessage)" }
    } catch {
        Write-Step "  PowerShell signing failed: $($_.Exception.Message)"
    }
    if (-not $signed) {
        $signtool = Find-SignTool
        if (-not $signtool) { throw 'Could not sign the package: PowerShell could not, and signtool.exe (Windows SDK) was not found.' }
        Write-Step "  trying $signtool"
        & $signtool sign /sm /s My /sha1 $cert.Thumbprint /fd sha256 $cat
        if ($LASTEXITCODE -ne 0) { throw "signtool failed ($LASTEXITCODE)." }
    }
    $check = Get-AuthenticodeSignature -FilePath $cat
    if ($check.Status -ne 'Valid') { throw "The package signature isn't valid: $($check.Status) $($check.StatusMessage)" }
    Write-Step '  signed.'

    # 4. The device and its driver.
    Add-GpSetupApi
    $inf = Join-Path $GpStage 'GyroPhoneInput.inf'
    $devices = @(Get-GpDevices)
    if ($devices.Count -eq 0) {
        Write-Step 'Creating the "GyroPhone virtual mouse and keyboard" device...'
        [GpSetup]::CreateRootDevice($GpHardwareId)
    }
    Write-Step 'Installing the driver on it...'
    $reboot = [GpSetup]::InstallDriver($GpHardwareId, $inf)
    $devices = @(Get-GpDevices)
    # 5. Only this user (plus System and administrators) may open it; the INF alone lets in nobody else.
    $user = New-Object Security.Principal.SecurityIdentifier($UserSid)  # throws on anything that isn't a SID
    $sddl = "D:P(A;;GA;;;SY)(A;;GA;;;BA)(A;;GRGW;;;$($user.Value))"
    $who = try { $user.Translate([Security.Principal.NTAccount]).Value } catch { $user.Value }
    foreach ($d in $devices) { [GpSetup]::SetSecurity($d.InstanceId, $sddl) }
    Write-Step "  only $who (and administrators) may use it."
    # An update only takes effect once the device restarts: Windows keeps the old driver running till then.
    if (-not $reboot) {
        foreach ($d in $devices) {
            Write-Step "Restarting $($d.InstanceId) so the new driver runs..."
            & pnputil.exe /restart-device "$($d.InstanceId)" | Out-Null
            if ($LASTEXITCODE -ne 0) {
                Write-Step '  Windows could not restart it now (the companion may be holding it). Exit the companion and run install.cmd again, or restart Windows.'
            }
        }
        $devices = @(Get-GpDevices)
    }
    foreach ($d in $devices) { Write-Step "  $($d.FriendlyName): $($d.Status)" }
    try { Remove-GpOldStage } catch { Write-Step "  $GpOldStage could not be removed: $($_.Exception.Message)" }
    if ($reboot) { Write-Step 'Windows wants a restart to finish.' }
    Write-Done 'Done. Start (or restart) the GyroPhone companion and turn on Performance > Keyboard and mouse > Use input driver to send keys and mouse through it.'
    $code = 0
} catch {
    Write-Fail $_.Exception.Message
    $code = 1
}
Wait-Close
exit $code

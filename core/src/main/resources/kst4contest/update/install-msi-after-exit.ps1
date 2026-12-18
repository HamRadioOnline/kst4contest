# Waits for KST4Contest to exit, re-checks hash and signature right before the install, then runs the installer.
# All inputs come from environment variables; nothing is read from the command line.
# Every way out of this script goes through Finish, which writes one line to KST4C_UPDATE_HELPER_LOG first.
$ErrorActionPreference = 'Stop'

function Write-HelperLog([string]$Message) {
    try {
        Add-Content -LiteralPath $env:KST4C_UPDATE_HELPER_LOG -Value ('{0:o} {1}' -f (Get-Date), $Message)
    } catch {
    }
}

function Finish([int]$Code, [string]$Reason) {
    Write-HelperLog ('exit {0}: {1}' -f $Code, $Reason)
    exit $Code
}

try {
    Wait-Process -Id ([int]$env:KST4C_UPDATE_PID) -Timeout 60 -ErrorAction SilentlyContinue
    if (Get-Process -Id ([int]$env:KST4C_UPDATE_PID) -ErrorAction SilentlyContinue) {
        Finish 4 'application still running after the wait, not installing'
    }

    $hash = (Get-FileHash -LiteralPath $env:KST4C_UPDATE_FILE -Algorithm SHA256).Hash
    if ($hash -ne $env:KST4C_UPDATE_SHA256) {
        Finish 2 'hash mismatch'
    }

    $signature = Get-AuthenticodeSignature -LiteralPath $env:KST4C_UPDATE_FILE
    if ($signature.Status -ne 'Valid' -or $null -eq $signature.SignerCertificate -or
        $signature.SignerCertificate.Subject -ne $env:KST4C_UPDATE_PUBLISHER) {
        Finish 3 'signature check failed'
    }

    $p = Start-Process -FilePath "$env:SystemRoot\System32\msiexec.exe" -ArgumentList '/i', "`"$env:KST4C_UPDATE_FILE`"", '/qb', '/norestart', '/l*v', "`"$env:KST4C_UPDATE_LOG`"" -Wait -PassThru
    if ($null -eq $p.ExitCode) {
        Finish 5 'installer exit code unavailable'
    }
    Finish $p.ExitCode ('installer finished with code {0}' -f $p.ExitCode)
} catch {
    Finish 1 ('unexpected error: ' + $_.Exception.Message)
}

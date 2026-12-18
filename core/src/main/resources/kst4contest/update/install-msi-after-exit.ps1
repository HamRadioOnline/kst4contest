# Waits for KST4Contest to exit, re-checks hash and signature right before the install, then runs msiexec.
# All inputs come from environment variables; nothing is read from the command line.
$ErrorActionPreference = 'Stop'
try {
    Wait-Process -Id ([int]$env:KST4C_UPDATE_PID) -Timeout 60 -ErrorAction SilentlyContinue

    $hash = (Get-FileHash -LiteralPath $env:KST4C_UPDATE_FILE -Algorithm SHA256).Hash
    if ($hash -ne $env:KST4C_UPDATE_SHA256) { exit 2 }

    $signature = Get-AuthenticodeSignature -LiteralPath $env:KST4C_UPDATE_FILE
    if ($signature.Status -ne 'Valid' -or $null -eq $signature.SignerCertificate -or
        $signature.SignerCertificate.Subject -ne $env:KST4C_UPDATE_PUBLISHER) { exit 3 }

    Start-Process -FilePath "$env:SystemRoot\System32\msiexec.exe" -ArgumentList '/i', "`"$env:KST4C_UPDATE_FILE`"", '/qb', '/norestart', '/l*v', "`"$env:KST4C_UPDATE_LOG`"" -Wait
} catch {
    exit 1
}

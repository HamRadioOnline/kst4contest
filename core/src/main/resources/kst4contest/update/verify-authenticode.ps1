# Exit 0 only when the file carries a valid Authenticode signature from the expected publisher.
# All inputs come from environment variables; nothing is read from the command line.
$ErrorActionPreference = 'Stop'
try {
    $signature = Get-AuthenticodeSignature -LiteralPath $env:KST4C_UPDATE_FILE
    if ($signature.Status -eq 'Valid' -and $null -ne $signature.SignerCertificate -and
        $signature.SignerCertificate.Subject -eq $env:KST4C_UPDATE_PUBLISHER) {
        exit 0
    }
} catch {
}
exit 1

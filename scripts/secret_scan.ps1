$ErrorActionPreference = 'Stop'
$repoRoot = Split-Path -Parent $PSScriptRoot
$textExtensions = @('.ps1', '.sh', '.kt', '.kts', '.sql', '.toml', '.json', '.xml', '.md', '.properties', '.yml', '.yaml', '.ts')
$patterns = @(
    ('sb_' + 'secret_[A-Za-z0-9_-]{20,}'),
    'SUPABASE_SERVICE_ROLE_KEY\s*=\s*\S+',
    '-----BEGIN (RSA |EC |OPENSSH )?PRIVATE KEY-----'
)
$files = git -C $repoRoot ls-files --cached --others --exclude-standard
$failed = $false

foreach ($file in $files) {
    if ([System.IO.Path]::GetExtension($file) -notin $textExtensions) { continue }
    if ($file -eq 'scripts/secret_scan.ps1' -or $file -eq 'scripts/secret_scan.sh') { continue }
    $path = Join-Path $repoRoot $file
    if (-not (Test-Path -LiteralPath $path -PathType Leaf)) { continue }
    foreach ($pattern in $patterns) {
        if (Select-String -LiteralPath $path -Pattern $pattern -Quiet) {
            Write-Host "[secret-scan] Potential credential pattern in $file"
            $failed = $true
            break
        }
    }
}

if ($failed) { exit 1 }
Write-Host '[secret-scan] No credential patterns found in non-ignored text files.'

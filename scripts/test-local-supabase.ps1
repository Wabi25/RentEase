$ErrorActionPreference = 'Stop'

$registryPaths = @(
    [Environment]::GetEnvironmentVariable('Path', 'Machine')
    [Environment]::GetEnvironmentVariable('Path', 'User')
) | Where-Object { -not [string]::IsNullOrWhiteSpace($_) }
$env:Path = (@($registryPaths) + @($env:Path -split ';') | Where-Object { $_ } | Select-Object -Unique) -join ';'

$dockerBin = Join-Path $env:ProgramFiles 'Docker\Docker\resources\bin'
if ((Test-Path (Join-Path $dockerBin 'docker.exe')) -and ($env:Path -notlike "*$dockerBin*")) {
    $env:Path = "$env:Path;$dockerBin"
}

$npx = (Get-Command npx.cmd -ErrorAction Stop).Source
$node = (Get-Command node.exe -ErrorAction Stop).Source
$docker = Get-Command docker.exe -ErrorAction SilentlyContinue
$apiTest = Join-Path $PSScriptRoot 'test-storage-access.mjs'
$failed = $false

function Write-SafeOutput {
    param([object]$Value)

    $line = [string]$Value
    if ($line -match '(?i)(anon.?key|service.?role.?key|jwt.?secret|secret.?key|db.?password|access.?token)') {
        Write-Host '<redacted local credential output>'
        return
    }
    $line = [regex]::Replace($line, '(?i)\beyJ[A-Za-z0-9._-]{20,}\b', '<redacted JWT>')
    Write-Host $line
}

function Invoke-LocalCommand {
    param(
        [string]$Label,
        [string]$Executable,
        [string[]]$Arguments
    )

    Write-Host "`n> $Label"
    $previousErrorPreference = $ErrorActionPreference
    try {
        $ErrorActionPreference = 'Continue'
        $output = & $Executable @Arguments 2>&1
        $exitCode = $LASTEXITCODE
    }
    finally {
        $ErrorActionPreference = $previousErrorPreference
    }
    foreach ($line in $output) {
        Write-SafeOutput $line
    }
    Write-Host "$Label exit code: $exitCode"
    if ($exitCode -ne 0) {
        throw "$Label failed with exit code $exitCode."
    }
}

try {
    if (-not $docker) {
        throw 'Docker CLI was not found on the refreshed PATH; install nothing automatically.'
    }

    Invoke-LocalCommand 'npx supabase start' $npx @('supabase', 'start')
    Invoke-LocalCommand 'npx supabase db reset (local only)' $npx @('supabase', 'db', 'reset')
    Invoke-LocalCommand 'npx supabase test db (local only)' $npx @('supabase', 'test', 'db')
    Invoke-LocalCommand 'node scripts/test-storage-access.mjs' $node @($apiTest)
}
catch {
    $failed = $true
    Write-Host "Local test run failed: $($_.Exception.Message)"
}
finally {
    try {
        Invoke-LocalCommand 'npx supabase stop (cleanup)' $npx @('supabase', 'stop')
    }
    catch {
        $failed = $true
        Write-Host "Supabase cleanup failed: $($_.Exception.Message)"
    }

    if (-not $docker) {
        $failed = $true
        Write-Host 'Cannot verify Supabase container cleanup because Docker CLI is unavailable.'
    }
    else {
        $containers = & $docker.Source ps -a --filter 'name=rentease' --format '{{.Names}}' 2>&1
        $dockerExitCode = $LASTEXITCODE
        if ($dockerExitCode -ne 0) {
            $failed = $true
            Write-Host "Docker cleanup verification failed with exit code $dockerExitCode."
        }
        elseif (@($containers | Where-Object { -not [string]::IsNullOrWhiteSpace([string]$_) }).Count -gt 0) {
            $failed = $true
            Write-Host 'Supabase containers are still present:'
            $containers | ForEach-Object { Write-Host ([string]$_) }
        }
        else {
            Write-Host 'No RentEase Supabase containers remain.'
        }
    }
}

if ($failed) {
    exit 1
}

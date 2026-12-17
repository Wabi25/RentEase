param(
    [switch]$DryRun,
    [switch]$Verify
)

$ErrorActionPreference = 'Stop'
$repoRoot = Split-Path -Parent $PSScriptRoot
$envFile = Join-Path $repoRoot '.env.local'
Set-Location $repoRoot

function Read-LocalEnv {
    $values = @{}
    if (-not (Test-Path -LiteralPath $envFile)) {
        return $values
    }

    foreach ($line in Get-Content -LiteralPath $envFile) {
        if ($line -match '^\s*([A-Z_][A-Z0-9_]*)\s*=\s*(.*?)\s*$') {
            $value = $Matches[2].Trim()
            if ($value.Length -ge 2 -and (($value.StartsWith('"') -and $value.EndsWith('"')) -or ($value.StartsWith("'") -and $value.EndsWith("'")))) {
                $value = $value.Substring(1, $value.Length - 2)
            }
            $values[$Matches[1]] = $value
        }
    }
    return $values
}

function Test-Tool {
    param([string]$Name, [string]$InstallHint)
    if (Get-Command $Name -ErrorAction SilentlyContinue) {
        Write-Host "[ok] $Name"
        return $true
    }
    Write-Host "[missing] $Name - $InstallHint"
    return $false
}

function Test-EnvIgnored {
    git check-ignore -q .env.local 2>$null
    return ($LASTEXITCODE -eq 0)
}

function Test-SupabaseCli {
    if (Get-Command 'supabase' -ErrorAction SilentlyContinue) {
        Write-Host '[ok] supabase CLI'
        return $true
    }
    if (Test-Path -LiteralPath (Join-Path $repoRoot 'node_modules\.bin\supabase.cmd')) {
        Write-Host '[ok] supabase CLI available through npx'
        return $true
    }
    Write-Host '[missing] supabase CLI - scoop bucket add supabase https://github.com/supabase/scoop-bucket.git; scoop install supabase'
    Write-Host '          npm alternative: npm install --save-dev supabase, then run npx supabase'
    return $false
}

function Show-Sha1 {
    param([string]$Label, [string]$Keystore, [string]$Alias, [string]$StorePassword)
    if (-not (Test-Path -LiteralPath $Keystore)) {
        Write-Host "$Label SHA-1: unavailable (keystore not found)"
        return
    }
    $keytool = Get-Command keytool -ErrorAction SilentlyContinue
    if (-not $keytool) {
        Write-Host "$Label SHA-1: unavailable (install a JDK with keytool)"
        return
    }
    $args = @('-list', '-v', '-keystore', $Keystore)
    if ($Alias) { $args += @('-alias', $Alias) }
    if ($StorePassword) { $args += @('-storepass', $StorePassword) }
    $result = & $keytool.Source @args 2>&1
    if ($LASTEXITCODE -ne 0) {
        Write-Host "$Label SHA-1: could not read keystore; check its password and alias"
        return
    }
    $sha1Line = $result | Where-Object { $_ -match '^\s*SHA1:\s*' } | Select-Object -First 1
    if ($sha1Line) {
        Write-Host "$Label $($sha1Line.Trim())"
    } else {
        Write-Host "$Label SHA-1: not reported by keytool"
    }
}

function verify_setup {
    $ok = $true
    $tools = @(
        @('git', 'winget install --id Git.Git'),
        @('node', 'winget install --id OpenJS.NodeJS.LTS'),
        @('npm', 'Install Node.js LTS, which includes npm'),
        @('java', 'Install a supported JDK (for example: winget install EclipseAdoptium.Temurin.17.JDK)'),
        @('keytool', 'Install a JDK that includes keytool'),
        @('firebase', 'npm install -g firebase-tools'),
        @('gh', 'winget install --id GitHub.cli'),
        @('gradle', 'Install Gradle from https://gradle.org/install/')
    )
    foreach ($tool in $tools) {
        if (-not (Test-Tool -Name $tool[0] -InstallHint $tool[1])) { $ok = $false }
    }
    if (-not (Test-SupabaseCli)) { $ok = $false }

    $sdk = $env:ANDROID_SDK_ROOT
    if (-not $sdk) { $sdk = $env:ANDROID_HOME }
    if (-not $sdk) { $sdk = Join-Path $env:LOCALAPPDATA 'Android\Sdk' }
    if (Test-Path -LiteralPath $sdk) {
        Write-Host "[ok] Android SDK: configured"
    } else {
        Write-Host "[missing] Android SDK - winget install --id Google.AndroidStudio; install SDK and set ANDROID_HOME"
        $ok = $false
    }

    $values = Read-LocalEnv
    foreach ($key in @('SUPABASE_PROJECT_REF', 'SUPABASE_URL', 'SUPABASE_ANON_KEY', 'FIREBASE_PROJECT_ID', 'FIREBASE_APPLICATION_ID')) {
        if ($values.ContainsKey($key) -and -not [string]::IsNullOrWhiteSpace($values[$key])) {
            Write-Host "[ok] $key configured"
        } else {
            Write-Host "[missing] $key in .env.local"
            $ok = $false
        }
    }

    if (-not (Test-EnvIgnored)) {
        Write-Host "[error] .env.local is not ignored by Git; review .gitignore before adding local values"
        $ok = $false
    }
    if (Test-Path -LiteralPath (Join-Path $repoRoot 'app\google-services.json')) {
        Write-Host "[ok] app/google-services.json exists locally (ignored file)"
    } else {
        Write-Host "[missing] app/google-services.json - add the Firebase Android config locally"
        $ok = $false
    }

    & (Join-Path $PSScriptRoot 'secret_scan.ps1')
    if ($LASTEXITCODE -ne 0) { $ok = $false }
    Write-Host "Billing reminder: verify manually that no paid plan/card was enabled."
    return $ok
}

Write-Host 'RentEase local setup preflight'
Test-Tool -Name 'git' -InstallHint 'winget install --id Git.Git' | Out-Null
Test-Tool -Name 'node' -InstallHint 'winget install --id OpenJS.NodeJS.LTS' | Out-Null
Test-Tool -Name 'npm' -InstallHint 'Install Node.js LTS, which includes npm' | Out-Null
Test-Tool -Name 'java' -InstallHint 'Install a supported JDK (for example: winget install EclipseAdoptium.Temurin.17.JDK)' | Out-Null
Test-SupabaseCli | Out-Null
Test-Tool -Name 'firebase' -InstallHint 'npm install -g firebase-tools' | Out-Null
Test-Tool -Name 'gh' -InstallHint 'winget install --id GitHub.cli' | Out-Null
Test-Tool -Name 'keytool' -InstallHint 'Install a JDK that includes keytool' | Out-Null
Test-Tool -Name 'gradle' -InstallHint 'Install Gradle from https://gradle.org/install/' | Out-Null
& (Join-Path $PSScriptRoot 'secret_scan.ps1')
if ($LASTEXITCODE -ne 0) { exit 1 }

$debugKeystore = Join-Path $env:USERPROFILE '.android\debug.keystore'
Show-Sha1 -Label 'Debug' -Keystore $debugKeystore -Alias 'androiddebugkey' -StorePassword 'android'
if ($env:RENTEASE_RELEASE_KEYSTORE) {
    Show-Sha1 -Label 'Release' -Keystore $env:RENTEASE_RELEASE_KEYSTORE -Alias '' -StorePassword ''
} else {
    Write-Host 'Release SHA-1: unavailable (set RENTEASE_RELEASE_KEYSTORE locally; keytool may prompt for its password)'
}

if ($Verify) {
    if (-not (verify_setup)) { exit 1 }
    Write-Host 'Local setup checks passed.'
    exit 0
}

$values = Read-LocalEnv
$projectRef = $values['SUPABASE_PROJECT_REF']
if (-not $projectRef) {
    if ($DryRun) {
        Write-Host 'Dry run: would prompt for the Supabase project reference and save it to ignored .env.local.'
    } else {
        $projectRef = Read-Host 'Supabase project reference (not a password or key)'
        if ($projectRef -notmatch '^[a-z0-9-]+$') {
            throw 'The project reference must contain only lowercase letters, digits, or hyphens.'
        }
        if (-not (Test-EnvIgnored)) {
            throw '.env.local is not ignored by Git; refusing to write local configuration.'
        }
        if (-not (Test-Path -LiteralPath $envFile)) {
            Set-Content -LiteralPath $envFile -Value '# Local-only public config; never put service-role keys or secrets here.' -Encoding utf8
        }
        Add-Content -LiteralPath $envFile -Value "SUPABASE_PROJECT_REF=$projectRef"
    }
}

if (-not $projectRef) { $projectRef = '<project-ref>' }
$commands = @(
    "npx supabase link --project-ref $projectRef",
    'npx supabase start',
    'npx supabase db reset',
    'npx supabase test db',
    'npx supabase db push',
    'npx supabase functions deploy <function-name>',
    'gradle :app:testDebugUnitTest',
    'firebase login'
)
Write-Host ''
Write-Host 'Suggested commands (printed only; review before running):'
foreach ($command in $commands) { Write-Host "  $command" }

if ($DryRun) {
    Write-Host 'Dry run complete; no files or cloud resources were changed.'
} else {
    Write-Host 'Preflight complete; no deployment, login, or cloud mutation was run.'
}

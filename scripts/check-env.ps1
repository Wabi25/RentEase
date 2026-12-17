[CmdletBinding()]
param()

$ErrorActionPreference = 'Continue'
$repoRoot = Split-Path -Parent $PSScriptRoot
$results = [System.Collections.Generic.List[bool]]::new()
$userPath = [Environment]::GetEnvironmentVariable('Path', 'User')
if ($userPath) { $env:Path = "$env:Path;$userPath" }
if (-not $env:ANDROID_HOME) {
    $env:ANDROID_HOME = [Environment]::GetEnvironmentVariable('ANDROID_HOME', 'User')
}
if (-not $env:ANDROID_SDK_ROOT) {
    $env:ANDROID_SDK_ROOT = [Environment]::GetEnvironmentVariable('ANDROID_SDK_ROOT', 'User')
}

function Add-Check {
    param([string]$Name, [bool]$Passed, [string]$Detail)
    $label = if ($Passed) { 'PASS' } else { 'FAIL' }
    Write-Host "[$label] $Name - $Detail"
    $script:results.Add($Passed)
}

function Invoke-VersionCheck {
    param(
        [string]$Name,
        [string]$Executable,
        [string[]]$Arguments,
        [string]$Pattern = '.+'
    )
    $command = Get-Command $Executable -ErrorAction SilentlyContinue
    if (-not $command) {
        Add-Check -Name $Name -Passed $false -Detail 'command not found on PATH'
        return
    }
    $output = & $command.Source @Arguments 2>&1 | Out-String
    $code = $LASTEXITCODE
    $match = [regex]::Match($output, $Pattern, [System.Text.RegularExpressions.RegexOptions]::IgnoreCase)
    if ($code -eq 0 -and $match.Success) {
        Add-Check -Name $Name -Passed $true -Detail $match.Value.Trim()
    } else {
        Add-Check -Name $Name -Passed $false -Detail "version command failed (exit $code)"
    }
}

Write-Host 'RentEase local environment check'
Write-Host "PowerShell: $($PSVersionTable.PSVersion)"

Invoke-VersionCheck -Name 'java' -Executable 'java' -Arguments @('-version') -Pattern '(?m)^(?:openjdk|java) version "[^"]+"|^openjdk [^\r\n]+'
Invoke-VersionCheck -Name 'adb' -Executable 'adb' -Arguments @('version') -Pattern '(?m)^Android Debug Bridge version [^\r\n]+'
Invoke-VersionCheck -Name 'sdkmanager' -Executable 'sdkmanager' -Arguments @('--version') -Pattern '(?m)^\d+(?:\.\d+)*'

$wrapper = Join-Path $repoRoot 'gradlew.bat'
$wrapperJar = Join-Path $repoRoot 'gradle\wrapper\gradle-wrapper.jar'
$wrapperProperties = Join-Path $repoRoot 'gradle\wrapper\gradle-wrapper.properties'
if (-not (Test-Path -LiteralPath $wrapper)) {
    Add-Check -Name 'gradle wrapper' -Passed $false -Detail 'gradlew.bat is missing'
} elseif (-not (Test-Path -LiteralPath $wrapperJar) -or -not (Test-Path -LiteralPath $wrapperProperties)) {
    Add-Check -Name 'gradle wrapper' -Passed $false -Detail 'wrapper JAR or properties file is missing'
} else {
    $output = & $wrapper '--version' 2>&1 | Out-String
    if ($LASTEXITCODE -eq 0 -and $output -match 'Gradle\s+([0-9][^\r\n]*)') {
        Add-Check -Name 'gradle wrapper' -Passed $true -Detail "Gradle $($Matches[1].Trim())"
    } else {
        Add-Check -Name 'gradle wrapper' -Passed $false -Detail 'gradlew.bat --version failed'
    }
}

Invoke-VersionCheck -Name 'node' -Executable 'node' -Arguments @('--version') -Pattern '(?m)^v?\d+\.\d+\.\d+'
Invoke-VersionCheck -Name 'npm' -Executable 'npm' -Arguments @('--version') -Pattern '(?m)^\d+\.\d+\.\d+'
Invoke-VersionCheck -Name 'git' -Executable 'git' -Arguments @('--version') -Pattern '(?m)^git version [^\r\n]+'
Invoke-VersionCheck -Name 'gh' -Executable 'gh' -Arguments @('--version') -Pattern '(?m)^gh version [^\r\n]+'

$docker = Get-Command docker -ErrorAction SilentlyContinue
if (-not $docker) {
    Add-Check -Name 'docker' -Passed $false -Detail 'Docker CLI not found; daemon not checked'
} else {
    $version = & $docker.Source '--version' 2>&1 | Out-String
    if ($LASTEXITCODE -eq 0) {
        $server = & $docker.Source 'info' '--format' '{{.ServerVersion}}' 2>&1 | Out-String
        if ($LASTEXITCODE -eq 0 -and -not [string]::IsNullOrWhiteSpace($server)) {
            Add-Check -Name 'docker' -Passed $true -Detail "$($version.Trim()); daemon $($server.Trim())"
        } else {
            Add-Check -Name 'docker' -Passed $false -Detail "$($version.Trim()); Docker daemon is not running or is unreachable"
        }
    } else {
        Add-Check -Name 'docker' -Passed $false -Detail 'Docker CLI version command failed'
    }
}

$supabaseLocal = Join-Path $repoRoot 'node_modules\.bin\supabase.cmd'
if (Test-Path -LiteralPath $supabaseLocal) {
    $output = & $supabaseLocal '--version' 2>&1 | Out-String
    if ($LASTEXITCODE -eq 0) {
        Add-Check -Name 'supabase' -Passed $true -Detail $output.Trim()
    } else {
        Add-Check -Name 'supabase' -Passed $false -Detail 'local Supabase CLI failed to report its version'
    }
} else {
    Add-Check -Name 'supabase' -Passed $false -Detail 'project-local CLI missing; install with npm install --save-dev supabase'
}

Invoke-VersionCheck -Name 'firebase' -Executable 'firebase' -Arguments @('--version') -Pattern '(?m)^\d+\.\d+\.\d+'
Invoke-VersionCheck -Name 'deno' -Executable 'deno' -Arguments @('--version') -Pattern '(?m)^deno \d+\.\d+\.\d+'
Invoke-VersionCheck -Name 'gitleaks' -Executable 'gitleaks' -Arguments @('version') -Pattern '(?m)^\d+\.\d+\.\d+'

$failed = @($results | Where-Object { -not $_ }).Count
Write-Host "Environment result: $($results.Count - $failed) PASS, $failed FAIL"
if ($failed -gt 0) { exit 1 }
exit 0

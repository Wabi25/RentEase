[CmdletBinding()]
param(
    [switch]$DryRun,
    [switch]$WithEmulator,
    [switch]$EnableDockerPrereqs,
    [string]$AndroidStudioPath,
    [string]$SdkPath
)

$ErrorActionPreference = 'Stop'
$repoRoot = Split-Path -Parent $PSScriptRoot

function Write-CommandLine {
    param([string]$Executable, [string[]]$Arguments)
    $quoted = @($Arguments | ForEach-Object {
        if ($_ -match '[\s";&|()<>]') { '"' + ($_ -replace '"', '\"') + '"' } else { $_ }
    })
    Write-Host ('COMMAND: ' + $Executable + ' ' + ($quoted -join ' '))
}

function Invoke-VisibleCommand {
    param(
        [string]$Executable,
        [string[]]$Arguments,
        [switch]$AllowFailure
    )
    Write-CommandLine -Executable $Executable -Arguments $Arguments
    if ($DryRun) {
        Write-Host '  DRY RUN: not executed'
        return $true
    }

    & $Executable @Arguments
    $code = $LASTEXITCODE
    if ($code -ne 0) {
        if ($AllowFailure) {
            Write-Host "  WARNING: exited with code $code"
            return $false
        }
        throw "Command failed with exit code $code`: $Executable"
    }
    return $true
}

function Find-AndroidStudio {
    param([string]$RequestedPath)
    $candidates = @()
    if ($RequestedPath) { $candidates += $RequestedPath }
    $candidates += @(
        (Join-Path $env:ProgramFiles 'Android\Android Studio'),
        (Join-Path $env:LOCALAPPDATA 'Programs\Android Studio'),
        (Join-Path $env:LOCALAPPDATA 'Android\Android Studio')
    )

    if (-not $RequestedPath) {
        $uninstallKeys = @(
            'HKLM:\SOFTWARE\Microsoft\Windows\CurrentVersion\Uninstall\*',
            'HKLM:\SOFTWARE\WOW6432Node\Microsoft\Windows\CurrentVersion\Uninstall\*',
            'HKCU:\SOFTWARE\Microsoft\Windows\CurrentVersion\Uninstall\*'
        )
        $installLocation = Get-ItemProperty $uninstallKeys -ErrorAction SilentlyContinue |
            Where-Object { $_.DisplayName -match '^Android Studio' -and $_.InstallLocation } |
            Select-Object -First 1 -ExpandProperty InstallLocation
        if ($installLocation) { $candidates += $installLocation }
    }

    foreach ($candidate in $candidates | Select-Object -Unique) {
        $resolved = $candidate
        if ((Split-Path -Leaf $candidate) -ieq 'studio64.exe') {
            $resolved = Split-Path -Parent $candidate
        }
        if (Test-Path -LiteralPath (Join-Path $resolved 'jbr\bin\java.exe')) {
            return (Resolve-Path -LiteralPath $resolved).Path
        }
    }
    throw 'Android Studio with its bundled jbr was not found. Pass -AndroidStudioPath with its install directory.'
}

function Test-WingetPackageInstalled {
    param([string]$PackageId)
    Write-CommandLine -Executable 'winget' -Arguments @(
        'list', '--id', $PackageId, '--exact',
        '--accept-source-agreements', '--disable-interactivity'
    )
    $output = & winget list --id $PackageId --exact --accept-source-agreements --disable-interactivity 2>&1 |
        Out-String
    return ($output -match [regex]::Escape($PackageId))
}

function Add-UserPathEntry {
    param([string]$Entry)
    $current = [Environment]::GetEnvironmentVariable('Path', 'User')
    $parts = @($current -split ';' | Where-Object { $_ })
    if ($parts | Where-Object { $_.TrimEnd('\') -ieq $Entry.TrimEnd('\') }) {
        Write-Host "User PATH already contains $Entry"
        return
    }
    $updated = (@($parts) + $Entry) -join ';'
    Write-Host "SET USER PATH += $Entry"
    if (-not $DryRun) {
        [Environment]::SetEnvironmentVariable('Path', $updated, 'User')
        $env:Path = "$env:Path;$Entry"
    }
}

function Set-UserEnvironmentValue {
    param([string]$Name, [string]$Value)
    $current = [Environment]::GetEnvironmentVariable($Name, 'User')
    if ($current -ieq $Value) {
        Write-Host "User $Name already set"
        return
    }
    Write-Host "SET USER $Name=$Value"
    if (-not $DryRun) {
        [Environment]::SetEnvironmentVariable($Name, $Value, 'User')
        Set-Item -Path "Env:$Name" -Value $Value
    }
}

function Test-Administrator {
    $identity = [Security.Principal.WindowsIdentity]::GetCurrent()
    $principal = New-Object Security.Principal.WindowsPrincipal($identity)
    return $principal.IsInRole([Security.Principal.WindowsBuiltInRole]::Administrator)
}

function Show-DockerPrerequisites {
    Write-Host '--- Docker / WSL2 prerequisites ---'
    $virtualization = Get-CimInstance Win32_Processor -ErrorAction SilentlyContinue |
        Where-Object { $null -ne $_.VirtualizationFirmwareEnabled } |
        Select-Object -First 1 -ExpandProperty VirtualizationFirmwareEnabled
    if ($null -eq $virtualization) {
        Write-Host 'Virtualization firmware state: unknown; verify Intel VT-x / AMD-V in BIOS or UEFI.'
    } elseif ($virtualization) {
        Write-Host 'Virtualization firmware state: enabled.'
    } else {
        Write-Host 'Virtualization firmware state: disabled. Enable Intel VT-x / AMD-V in BIOS or UEFI manually.'
    }

    $featureStates = @{}
    if (Test-Administrator) {
        foreach ($feature in @('Microsoft-Windows-Subsystem-Linux', 'VirtualMachinePlatform')) {
            $state = Get-WindowsOptionalFeature -Online -FeatureName $feature -ErrorAction SilentlyContinue
            if ($state) {
                $featureStates[$feature] = [string]$state.State
                Write-Host "$feature Windows feature: $($state.State)"
            } else {
                $featureStates[$feature] = 'Unknown'
                Write-Host "$feature Windows feature: unknown"
            }
        }
    } else {
        Write-Host 'Windows feature state: not queried (Administrator access is required to inspect optional features).'
        $featureStates['Microsoft-Windows-Subsystem-Linux'] = 'Unknown'
        $featureStates['VirtualMachinePlatform'] = 'Unknown'
    }

    $missing = @($featureStates.Values | Where-Object { $_ -ne 'Enabled' })
    if ($missing.Count -eq 0) {
        Write-Host 'WSL2 optional features are enabled. Check `wsl --status` after setup.'
        return
    }

    $dism = Get-Command dism.exe -ErrorAction SilentlyContinue
    if ($dism) {
        foreach ($feature in @('Microsoft-Windows-Subsystem-Linux', 'VirtualMachinePlatform')) {
            if ($featureStates[$feature] -eq 'Enabled') { continue }
            $arguments = @('/Online', '/Enable-Feature', "/FeatureName:$feature", '/All', '/NoRestart')
            if ($EnableDockerPrereqs) {
                if (-not (Test-Administrator)) {
                    Write-Host 'Docker prerequisites need an elevated PowerShell. No Windows feature was changed.'
                    Write-Host "Run as Administrator: dism.exe $($arguments -join ' ')"
                    continue
                }
                [void](Invoke-VisibleCommand -Executable $dism.Source -Arguments $arguments)
            } else {
                Write-CommandLine -Executable $dism.Source -Arguments $arguments
                Write-Host '  Not run. Re-run with -EnableDockerPrereqs from an elevated PowerShell only if you approve enabling this Windows feature.'
            }
        }
        if ($EnableDockerPrereqs -and (Test-Administrator)) {
            Write-Host 'Windows features were requested with /NoRestart. Reboot Windows before using Docker Desktop.'
        } else {
            Write-Host 'Enabling these features requires Administrator approval and a Windows reboot; the script will not reboot.'
        }
    }
}

Write-Host 'RentEase local tool installation'
Write-Host "Repository: $repoRoot"
if ($DryRun) { Write-Host 'Dry run enabled: commands and changes are shown but not executed.' }

$winget = Get-Command winget -ErrorAction SilentlyContinue
if (-not $winget) { throw 'winget is required to install the requested Windows tools.' }

$requestedPackages = @(
    @{ Id = 'GitHub.cli'; Command = 'gh' },
    @{ Id = 'Docker.DockerDesktop'; Command = 'docker' },
    @{ Id = 'DenoLand.Deno'; Command = 'deno' },
    @{ Id = 'Gitleaks.Gitleaks'; Command = 'gitleaks' }
)
$virtualizationEnabled = Get-CimInstance Win32_Processor -ErrorAction SilentlyContinue |
    Where-Object { $null -ne $_.VirtualizationFirmwareEnabled } |
    Select-Object -First 1 -ExpandProperty VirtualizationFirmwareEnabled
foreach ($package in $requestedPackages) {
    if (Get-Command $package.Command -ErrorAction SilentlyContinue) {
        Write-Host "[skip] $($package.Id): $($package.Command) is already on PATH"
        continue
    }
    if ($package.Command -eq 'docker' -and $virtualizationEnabled -eq $false) {
        Write-Host '[skip] Docker.DockerDesktop installation: firmware virtualization is disabled; enable Intel VT-x / AMD-V in BIOS or UEFI first'
        continue
    }
    if (Test-WingetPackageInstalled -PackageId $package.Id) {
        Write-Host "[skip] $($package.Id) is already installed; reopen PowerShell if its command is not on PATH"
        continue
    }
    $arguments = @(
        'install', '--id', $package.Id, '--exact',
        '--accept-source-agreements', '--accept-package-agreements', '--silent'
    )
    [void](Invoke-VisibleCommand -Executable $winget.Source -Arguments $arguments)
}

$firebase = Get-Command firebase -ErrorAction SilentlyContinue
if ($firebase) {
    Write-Host '[skip] firebase-tools is already installed'
} else {
    $npm = Get-Command npm -ErrorAction SilentlyContinue
    if (-not $npm) { throw 'Node.js/npm is required to install firebase-tools.' }
    [void](Invoke-VisibleCommand -Executable $npm.Source -Arguments @('install', '--global', 'firebase-tools'))
}

$supabasePackage = Join-Path $repoRoot 'node_modules\.bin\supabase.cmd'
$packageManifest = Join-Path $repoRoot 'package.json'
$hasSupabaseDependency = $false
if (Test-Path -LiteralPath $packageManifest) {
    $manifest = Get-Content -LiteralPath $packageManifest -Raw | ConvertFrom-Json
    $hasSupabaseDependency = $null -ne $manifest.devDependencies -and
        $null -ne $manifest.devDependencies.supabase
}
if (Test-Path -LiteralPath $supabasePackage) {
    Write-Host '[skip] Supabase CLI is already installed in this project'
} else {
    $npm = Get-Command npm -ErrorAction SilentlyContinue
    if (-not $npm) { throw 'Node.js/npm is required to install the project Supabase CLI.' }
    if ($hasSupabaseDependency) {
        [void](Invoke-VisibleCommand -Executable $npm.Source -Arguments @('install'))
    } else {
        [void](Invoke-VisibleCommand -Executable $npm.Source -Arguments @('install', '--save-dev', 'supabase'))
    }
}

$studio = Find-AndroidStudio -RequestedPath $AndroidStudioPath
$jbr = Join-Path $studio 'jbr'
if ($SdkPath) {
    $sdk = $SdkPath
} elseif ($env:ANDROID_HOME) {
    $sdk = $env:ANDROID_HOME
} elseif ($env:ANDROID_SDK_ROOT) {
    $sdk = $env:ANDROID_SDK_ROOT
} else {
    $sdk = Join-Path $env:LOCALAPPDATA 'Android\Sdk'
}
$sdk = [IO.Path]::GetFullPath($sdk)
if (-not (Test-Path -LiteralPath $sdk)) {
    throw "Android SDK directory was not found at $sdk. Install it in Android Studio or pass -SdkPath."
}

Set-UserEnvironmentValue -Name 'JAVA_HOME' -Value $jbr
Set-UserEnvironmentValue -Name 'ANDROID_HOME' -Value $sdk
Set-UserEnvironmentValue -Name 'ANDROID_SDK_ROOT' -Value $sdk
Add-UserPathEntry -Entry (Join-Path $sdk 'platform-tools')
Add-UserPathEntry -Entry (Join-Path $sdk 'cmdline-tools\latest\bin')

$gradleFile = Join-Path $repoRoot 'app\build.gradle.kts'
$compileSdk = 35
if (Test-Path -LiteralPath $gradleFile) {
    $gradleText = Get-Content -LiteralPath $gradleFile -Raw
    if ($gradleText -match 'compileSdk\s*=\s*(\d+)') { $compileSdk = [int]$Matches[1] }
}
$buildToolsVersion = "$compileSdk.0.0"
if ($compileSdk -eq 35) { $buildToolsVersion = '35.0.0' }

$sdkManager = Join-Path $sdk 'cmdline-tools\latest\bin\sdkmanager.bat'
$avdManager = Join-Path $sdk 'cmdline-tools\latest\bin\avdmanager.bat'
if (-not (Test-Path -LiteralPath $sdkManager)) {
    $existingSdkManager = Get-ChildItem (Join-Path $sdk 'cmdline-tools') -Filter 'sdkmanager.bat' -Recurse -ErrorAction SilentlyContinue |
        Select-Object -First 1 -ExpandProperty FullName
    if ($existingSdkManager) {
        $sdkManager = $existingSdkManager
        $avdManager = Join-Path (Split-Path -Parent $sdkManager) 'avdmanager.bat'
    }
}
if (-not (Test-Path -LiteralPath $sdkManager)) {
    Write-Host "Missing SDK manager: $sdkManager"
    Write-Host 'Install Android SDK Command-line Tools (latest) in Android Studio > SDK Manager, then rerun this script.'
    if ($DryRun) {
        Write-CommandLine -Executable $sdkManager -Arguments (@('install') + @(
            'platform-tools',
            "platforms;android-$compileSdk",
            "build-tools;$buildToolsVersion",
            'cmdline-tools;latest'
        ))
        Write-CommandLine -Executable $sdkManager -Arguments @('--licenses')
        Write-Host '  These SDK commands are not executable until Android SDK Command-line Tools are installed in Android Studio.'
    }
    Show-DockerPrerequisites
    exit 1
}

$sdkPackages = @(
    'platform-tools',
    "platforms;android-$compileSdk",
    "build-tools;$buildToolsVersion",
    'cmdline-tools;latest'
)
if ($WithEmulator) {
    $sdkPackages += @('emulator', "system-images;android-$compileSdk;google_apis;x86_64")
}
[void](Invoke-VisibleCommand -Executable $sdkManager -Arguments (@('install') + $sdkPackages))
[void](Invoke-VisibleCommand -Executable $sdkManager -Arguments @('--licenses'))

if ($WithEmulator) {
    $avdName = "RentEase_API_$compileSdk"
    $avdPath = Join-Path $env:USERPROFILE ".android\avd\$avdName.avd"
    if (Test-Path -LiteralPath $avdPath) {
        Write-Host "[skip] AVD $avdName already exists; it was not overwritten"
    } elseif (Test-Path -LiteralPath $avdManager) {
        $arguments = @('create', 'avd', '--name', $avdName, '--package', "system-images;android-$compileSdk;google_apis;x86_64", '--device', 'pixel_2')
        [void](Invoke-VisibleCommand -Executable $avdManager -Arguments $arguments)
    } else {
        Write-Host "avdmanager not found at $avdManager; emulator AVD creation skipped."
    }
}

Show-DockerPrerequisites
Write-Host 'Installation steps complete. Restart PowerShell to load persistent JAVA_HOME, ANDROID_HOME and PATH changes.'
if ($WithEmulator) { Write-Host 'Emulator AVD creation was requested; start it from Android Studio Device Manager.' }

param(
    [Parameter(Mandatory = $true)][string]$InstallerPath,
    [Parameter(Mandatory = $true)][long]$AppPid,
    [string]$AppExePath = "",
    [string]$TargetVersion = "",
    [string]$FallbackUrl = "",
    [string]$FallbackFile = "",
    [string]$FallbackSha256 = "",
    [Parameter(Mandatory = $true)][string]$StatusFile,
    [Parameter(Mandatory = $true)][string]$LogFile
)

$ErrorActionPreference = "Continue"

$updatesDir = Split-Path -Parent $StatusFile
if (-not (Test-Path $updatesDir)) {
    New-Item -ItemType Directory -Force -Path $updatesDir | Out-Null
}
$msiLog = Join-Path $updatesDir "msi-install.log"

function Write-Log([string]$message) {
    try {
        $stamp = (Get-Date).ToString("yyyy-MM-dd HH:mm:ss.fff")
        Add-Content -Path $LogFile -Value "[$stamp] $message" -Encoding UTF8
    } catch { }
}

function Write-Result([string]$status, [int]$exitCode, [string]$message) {
    try {
        $payload = @{
            status = $status
            targetVersion = $TargetVersion
            exitCode = $exitCode
            message = $message
            timestamp = [DateTimeOffset]::UtcNow.ToUnixTimeMilliseconds()
        } | ConvertTo-Json -Compress
        $utf8NoBom = New-Object System.Text.UTF8Encoding($false)
        [System.IO.File]::WriteAllText($StatusFile, $payload, $utf8NoBom)
    } catch {
        Write-Log "Failed to write status file: $_"
    }
}

function Find-MoonlightExe {
    $candidates = New-Object System.Collections.Generic.List[string]
    if (-not [string]::IsNullOrWhiteSpace($AppExePath) -and $AppExePath.EndsWith("Moonlight.exe", [System.StringComparison]::OrdinalIgnoreCase)) {
        $candidates.Add($AppExePath)
    }
    $candidates.Add((Join-Path $env:LOCALAPPDATA "Programs\Moonlight\Moonlight.exe"))
    $candidates.Add((Join-Path $env:LOCALAPPDATA "Moonlight\Moonlight.exe"))
    if ($env:ProgramFiles) {
        $candidates.Add((Join-Path $env:ProgramFiles "Moonlight\Moonlight.exe"))
    }
    if (${env:ProgramFiles(x86)}) {
        $candidates.Add((Join-Path ${env:ProgramFiles(x86)} "Moonlight\Moonlight.exe"))
    }
    foreach ($c in $candidates) {
        if (-not [string]::IsNullOrWhiteSpace($c) -and (Test-Path $c -PathType Leaf)) {
            return $c
        }
    }
    try {
        $lnk = Join-Path $env:APPDATA "Microsoft\Windows\Start Menu\Programs\Moonlight\Moonlight.lnk"
        if (Test-Path $lnk) {
            $shell = New-Object -ComObject WScript.Shell
            $target = $shell.CreateShortcut($lnk).TargetPath
            if (-not [string]::IsNullOrWhiteSpace($target) -and (Test-Path $target -PathType Leaf)) {
                return $target
            }
        }
    } catch { }
    return $null
}

function Test-MoonlightProcessesRunning {
    try {
        $p = Get-Process -Id $AppPid -ErrorAction SilentlyContinue
        if ($null -ne $p) { return $true }
    } catch { }
    if (-not [string]::IsNullOrWhiteSpace($AppExePath) -and $AppExePath.EndsWith("Moonlight.exe", [System.StringComparison]::OrdinalIgnoreCase)) {
        try {
            $installDir = Split-Path -Parent $AppExePath
            $procs = Get-Process -Name "Moonlight" -ErrorAction SilentlyContinue
            foreach ($mp in $procs) {
                try {
                    if ($mp.Path -and $mp.Path.StartsWith($installDir, [System.StringComparison]::OrdinalIgnoreCase)) {
                        return $true
                    }
                } catch { return $true }
            }
        } catch { }
    }
    return $false
}

function Stop-StragglerMoonlightProcesses {
    try {
        $p = Get-Process -Id $AppPid -ErrorAction SilentlyContinue
        if ($null -ne $p) {
            Write-Log "Force-stopping Moonlight PID $AppPid"
            Stop-Process -Id $AppPid -Force -ErrorAction SilentlyContinue
        }
    } catch { }
    if (-not [string]::IsNullOrWhiteSpace($AppExePath) -and $AppExePath.EndsWith("Moonlight.exe", [System.StringComparison]::OrdinalIgnoreCase)) {
        try {
            $installDir = Split-Path -Parent $AppExePath
            $procs = Get-Process -Name "Moonlight" -ErrorAction SilentlyContinue
            foreach ($mp in $procs) {
                try {
                    if ($mp.Path -and $mp.Path.StartsWith($installDir, [System.StringComparison]::OrdinalIgnoreCase)) {
                        Write-Log "Force-stopping Moonlight.exe PID $($mp.Id)"
                        Stop-Process -Id $mp.Id -Force -ErrorAction SilentlyContinue
                    }
                } catch { }
            }
        } catch { }
    }
}

function Start-MsiProcess([string]$msiPath, [bool]$interactive, [bool]$reinstall) {
    if (Test-Path $msiLog) { Remove-Item $msiLog -Force -ErrorAction SilentlyContinue }
    $sysRoot = if ($env:SystemRoot) { $env:SystemRoot } else { "C:\Windows" }
    $msiexec = Join-Path $sysRoot "System32\msiexec.exe"
    if ($reinstall) {
        $args = "/i `"$msiPath`" REINSTALL=ALL REINSTALLMODE=vomus /passive /norestart /L*V `"$msiLog`""
    } elseif ($interactive) {
        $args = "/i `"$msiPath`" /L*V `"$msiLog`""
    } else {
        $args = "/i `"$msiPath`" /passive /norestart /L*V `"$msiLog`""
    }
    Write-Log "Launching $msiexec $args"
    $psi = New-Object System.Diagnostics.ProcessStartInfo
    $psi.FileName = $msiexec
    $psi.Arguments = $args
    $psi.UseShellExecute = $false
    return [System.Diagnostics.Process]::Start($psi)
}

function Start-ExeProcess([string]$exePath) {
    Write-Log "Launching EXE installer $exePath"
    $psi = New-Object System.Diagnostics.ProcessStartInfo
    $psi.FileName = $exePath
    $psi.UseShellExecute = $true
    return [System.Diagnostics.Process]::Start($psi)
}

Add-Type -AssemblyName System.Windows.Forms
Add-Type -AssemblyName System.Drawing
[System.Windows.Forms.Application]::EnableVisualStyles()

$bgColor = [System.Drawing.Color]::FromArgb(14, 17, 27)
$cardColor = [System.Drawing.Color]::FromArgb(24, 30, 46)
$trackColor = [System.Drawing.Color]::FromArgb(35, 42, 64)
$accentColor = [System.Drawing.Color]::FromArgb(29, 185, 84)
$mutedColor = [System.Drawing.Color]::FromArgb(164, 173, 198)
$errorColor = [System.Drawing.Color]::FromArgb(239, 108, 108)

$form = New-Object System.Windows.Forms.Form
$form.Text = "Moonlight Updater"
$form.ClientSize = New-Object System.Drawing.Size(460, 215)
$form.FormBorderStyle = [System.Windows.Forms.FormBorderStyle]::FixedDialog
$form.MaximizeBox = $false
$form.MinimizeBox = $true
$form.StartPosition = [System.Windows.Forms.FormStartPosition]::CenterScreen
$form.BackColor = $bgColor
$form.ForeColor = [System.Drawing.Color]::White
$form.ShowInTaskbar = $true

$titleLabel = New-Object System.Windows.Forms.Label
$titleLabel.Location = New-Object System.Drawing.Point(24, 22)
$titleLabel.Size = New-Object System.Drawing.Size(412, 28)
$titleLabel.Font = New-Object System.Drawing.Font("Segoe UI", 14, [System.Drawing.FontStyle]::Bold)
$titleLabel.ForeColor = [System.Drawing.Color]::White
if ([string]::IsNullOrWhiteSpace($TargetVersion)) {
    $titleLabel.Text = "Updating Moonlight"
} else {
    $titleLabel.Text = "Updating Moonlight to $TargetVersion"
}
$form.Controls.Add($titleLabel)

$statusLabel = New-Object System.Windows.Forms.Label
$statusLabel.Location = New-Object System.Drawing.Point(24, 58)
$statusLabel.Size = New-Object System.Drawing.Size(412, 46)
$statusLabel.Font = New-Object System.Drawing.Font("Segoe UI", 9.5)
$statusLabel.ForeColor = $mutedColor
$statusLabel.Text = "Closing Moonlight before applying the update..."
$form.Controls.Add($statusLabel)

$progressTrack = New-Object System.Windows.Forms.Panel
$progressTrack.Location = New-Object System.Drawing.Point(24, 114)
$progressTrack.Size = New-Object System.Drawing.Size(412, 8)
$progressTrack.BackColor = $trackColor
$form.Controls.Add($progressTrack)

$progressFill = New-Object System.Windows.Forms.Panel
$progressFill.Location = New-Object System.Drawing.Point(0, 0)
$progressFill.Size = New-Object System.Drawing.Size(40, 8)
$progressFill.BackColor = $accentColor
$progressTrack.Controls.Add($progressFill)

$retryBtn = New-Object System.Windows.Forms.Button
$retryBtn.Location = New-Object System.Drawing.Point(24, 152)
$retryBtn.Size = New-Object System.Drawing.Size(96, 34)
$retryBtn.FlatStyle = [System.Windows.Forms.FlatStyle]::Flat
$retryBtn.BackColor = $accentColor
$retryBtn.ForeColor = [System.Drawing.Color]::Black
$retryBtn.Font = New-Object System.Drawing.Font("Segoe UI", 9, [System.Drawing.FontStyle]::Bold)
$retryBtn.FlatAppearance.BorderSize = 0
$retryBtn.Text = "Retry"
$retryBtn.Visible = $false
$form.Controls.Add($retryBtn)

$interactiveBtn = New-Object System.Windows.Forms.Button
$interactiveBtn.Location = New-Object System.Drawing.Point(130, 152)
$interactiveBtn.Size = New-Object System.Drawing.Size(172, 34)
$interactiveBtn.FlatStyle = [System.Windows.Forms.FlatStyle]::Flat
$interactiveBtn.BackColor = $cardColor
$interactiveBtn.ForeColor = [System.Drawing.Color]::White
$interactiveBtn.Font = New-Object System.Drawing.Font("Segoe UI", 9, [System.Drawing.FontStyle]::Regular)
$interactiveBtn.FlatAppearance.BorderColor = $trackColor
$interactiveBtn.Text = "Run Interactive Installer"
$interactiveBtn.Visible = $false
$form.Controls.Add($interactiveBtn)

$launchBtn = New-Object System.Windows.Forms.Button
$launchBtn.Location = New-Object System.Drawing.Point(312, 152)
$launchBtn.Size = New-Object System.Drawing.Size(124, 34)
$launchBtn.FlatStyle = [System.Windows.Forms.FlatStyle]::Flat
$launchBtn.BackColor = $cardColor
$launchBtn.ForeColor = [System.Drawing.Color]::White
$launchBtn.Font = New-Object System.Drawing.Font("Segoe UI", 9, [System.Drawing.FontStyle]::Regular)
$launchBtn.FlatAppearance.BorderColor = $trackColor
$launchBtn.Text = "Open Moonlight"
$launchBtn.Visible = $false
$form.Controls.Add($launchBtn)

function Set-ProgressFraction([double]$frac) {
    $clamped = [Math]::Max(0.0, [Math]::Min(1.0, $frac))
    $w = [int]([Math]::Round(412.0 * $clamped))
    $progressFill.Width = $w
}

function Show-ErrorState([string]$msg, [int]$exitCode) {
    $script:phase = "FAILED"
    $statusLabel.ForeColor = $errorColor
    $statusLabel.Text = $msg
    $retryBtn.Visible = $true
    $interactiveBtn.Visible = $InstallerPath.EndsWith(".msi", [System.StringComparison]::OrdinalIgnoreCase)
    $launchBtn.Visible = $true
    Write-Result "failed" $exitCode $msg
}

$script:phase = "WAIT_EXIT"
$script:ticks = 0
$script:installProc = $null
$script:activeInstaller = $InstallerPath
$script:msiRetries1618 = 0
$script:triedReinstall = $false
$script:triedInteractive = $false
$script:triedFallbackExe = $false

Write-Log "Updater started. Installer=$InstallerPath AppPid=$AppPid AppExePath=$AppExePath TargetVersion=$TargetVersion"
if (Test-Path $StatusFile) { Remove-Item $StatusFile -Force -ErrorAction SilentlyContinue }

$timer = New-Object System.Windows.Forms.Timer
$timer.Interval = 50

$retryBtn.Add_Click({
    $statusLabel.ForeColor = $mutedColor
    $retryBtn.Visible = $false
    $interactiveBtn.Visible = $false
    $launchBtn.Visible = $false
    $script:msiRetries1618 = 0
    $script:triedReinstall = $false
    $script:triedInteractive = $false
    $script:activeInstaller = $InstallerPath
    $script:ticks = 0
    $script:phase = "WAIT_EXIT"
})

$interactiveBtn.Add_Click({
    $statusLabel.ForeColor = $mutedColor
    $retryBtn.Visible = $false
    $interactiveBtn.Visible = $false
    $launchBtn.Visible = $false
    $script:triedInteractive = $true
    try {
        $statusLabel.Text = "Opening Windows Installer wizard..."
        Set-ProgressFraction 0.45
        $script:installProc = Start-MsiProcess $InstallerPath $true $false
        $script:ticks = 0
        $script:phase = "WAIT_INSTALL"
    } catch {
        Show-ErrorState "Could not launch interactive installer: $($_.Exception.Message)" -1
    }
})

$launchBtn.Add_Click({
    $exe = Find-MoonlightExe
    if ($null -ne $exe) {
        Start-Process -FilePath $exe
    }
    $form.Close()
})

$timer.Add_Tick({
    $script:ticks++

    if ($script:phase -eq "WAIT_EXIT") {
        $pct = [Math]::Min(0.25, 0.05 + ($script:ticks * 0.003))
        Set-ProgressFraction $pct
        $stillRunning = Test-MoonlightProcessesRunning
        if (-not $stillRunning) {
            Write-Log "Moonlight process exited cleanly."
            $script:ticks = 0
            $script:phase = "SETTLE"
            $statusLabel.Text = "Preparing installer..."
            return
        }
        if ($script:ticks -eq 70) {
            $statusLabel.Text = "Waiting for Moonlight to finish closing..."
            Stop-StragglerMoonlightProcesses
        }
        if ($script:ticks -ge 160) {
            Stop-StragglerMoonlightProcesses
            if (Test-MoonlightProcessesRunning) {
                Show-ErrorState "Moonlight is still running and could not be closed automatically. Close Moonlight and click Retry." 1
                return
            }
            $script:ticks = 0
            $script:phase = "SETTLE"
        }
        return
    }

    if ($script:phase -eq "SETTLE") {
        Set-ProgressFraction 0.28
        if ($script:ticks -ge 12) {
            $script:ticks = 0
            $script:phase = "START_INSTALL"
        }
        return
    }

    if ($script:phase -eq "START_INSTALL") {
        Set-ProgressFraction 0.35
        if (-not (Test-Path $script:activeInstaller)) {
            Show-ErrorState "Installer file was not found: $($script:activeInstaller)" 2
            return
        }
        try {
            $statusLabel.Text = "Installing the update (this can take 10-30 seconds)..."
            if ($script:activeInstaller.EndsWith(".msi", [System.StringComparison]::OrdinalIgnoreCase)) {
                $script:installProc = Start-MsiProcess $script:activeInstaller $script:triedInteractive $false
            } else {
                $script:installProc = Start-ExeProcess $script:activeInstaller
            }
            $script:ticks = 0
            $script:phase = "WAIT_INSTALL"
        } catch {
            Write-Log "Installer start failed: $_"
            Show-ErrorState "Could not start installer: $($_.Exception.Message)" -1
        }
        return
    }

    if ($script:phase -eq "RETRY_WAIT") {
        if ($script:ticks -ge 60) {
            $script:ticks = 0
            $script:phase = "START_INSTALL"
        }
        return
    }

    if ($script:phase -eq "WAIT_INSTALL") {
        if ($null -eq $script:installProc) {
            Show-ErrorState "Installer process did not start." -1
            return
        }
        if (-not $script:installProc.HasExited) {
            $frac = 0.35 + (0.50 * (1.0 - [Math]::Exp(-$script:ticks / 120.0)))
            Set-ProgressFraction $frac
            return
        }
        $code = $script:installProc.ExitCode
        Write-Log "Installer exited with code $code"

        if ($code -eq 0 -or $code -eq 3010 -or $code -eq 1641) {
            $script:ticks = 0
            $script:phase = "RELAUNCH"
            return
        }
        if ($code -eq 1618 -and $script:msiRetries1618 -lt 3) {
            $script:msiRetries1618++
            $statusLabel.Text = "Another Windows installation is busy; retrying ($($script:msiRetries1618)/3)..."
            $script:ticks = 0
            $script:phase = "RETRY_WAIT"
            return
        }
        if (($code -eq 1638 -or $code -eq 1603) -and -not $script:triedReinstall -and $script:activeInstaller.EndsWith(".msi", [System.StringComparison]::OrdinalIgnoreCase)) {
            $script:triedReinstall = $true
            $statusLabel.Text = "Reapplying installation package..."
            try {
                $script:installProc = Start-MsiProcess $script:activeInstaller $false $true
                $script:ticks = 0
                return
            } catch { }
        }
        if (-not $script:triedFallbackExe -and -not [string]::IsNullOrWhiteSpace($FallbackUrl) -and -not [string]::IsNullOrWhiteSpace($FallbackFile)) {
            $script:triedFallbackExe = $true
            $statusLabel.Text = "MSI installer returned code $code; trying the .exe installer..."
            $form.Refresh()
            try {
                [System.Net.ServicePointManager]::SecurityProtocol = [System.Net.SecurityProtocolType]::Tls12
                $fallbackDest = Join-Path $updatesDir $FallbackFile
                if (-not (Test-Path $fallbackDest)) {
                    $wc = New-Object System.Net.WebClient
                    $wc.Headers.Add("User-Agent", "Moonlight-Updater")
                    $wc.DownloadFile($FallbackUrl, $fallbackDest)
                }
                if (-not [string]::IsNullOrWhiteSpace($FallbackSha256)) {
                    $hash = (Get-FileHash -Path $fallbackDest -Algorithm SHA256).Hash.ToLowerInvariant()
                    if ($hash -ne $FallbackSha256.ToLowerInvariant()) {
                        Remove-Item $fallbackDest -Force -ErrorAction SilentlyContinue
                        throw "Fallback installer SHA-256 verification failed"
                    }
                }
                $script:activeInstaller = $fallbackDest
                $script:installProc = Start-ExeProcess $script:activeInstaller
                $script:ticks = 0
                return
            } catch {
                Write-Log "Fallback EXE failed: $_"
            }
        }
        Show-ErrorState "Installer exited with code $code. Click Retry or Run Interactive Installer." $code
        return
    }

    if ($script:phase -eq "RELAUNCH") {
        Set-ProgressFraction 1.0
        $exe = Find-MoonlightExe
        if ($null -ne $exe) {
            Write-Log "Relaunching Moonlight from $exe"
            Write-Result "ok" 0 "Updated cleanly."
            $statusLabel.Text = "Update complete! Opening Moonlight..."
            try {
                Start-Process -FilePath $exe
            } catch {
                Write-Log "Relaunch failed: $_"
            }
            $script:ticks = 0
            $script:phase = "CLOSE_SOON"
        } else {
            Write-Log "Installed cleanly, but Moonlight.exe could not be located."
            Write-Result "ok" 0 "Updated cleanly, launch Moonlight from the Start menu."
            Show-ErrorState "Update installed, but Moonlight.exe was not found in standard folders." 0
        }
        return
    }

    if ($script:phase -eq "CLOSE_SOON") {
        if ($script:ticks -ge 24) {
            $timer.Stop()
            $form.Close()
        }
    }
})

$form.Add_Shown({ $timer.Start() })
$form.Add_FormClosed({
    try { $timer.Stop(); $timer.Dispose() } catch { }
})

[void][System.Windows.Forms.Application]::Run($form)

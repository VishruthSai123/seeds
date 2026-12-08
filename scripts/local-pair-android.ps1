param(
  [int]$Port = 8799,
  [string]$Device = "",
  [string]$Label = "Seeds Android",
  [switch]$SkipLaunch
)

$ErrorActionPreference = "Stop"
$base = "http://127.0.0.1:$Port"

try {
  $health = Invoke-RestMethod "$base/api/health" -TimeoutSec 10
} catch {
  throw "No Seeds harness answered at $base. Start it with: pnpm dev:server"
}
if ($health.app -ne "openmausbot") { throw "$base is not a Seeds harness." }

$pair = Invoke-RestMethod -Method Post -Uri "$base/api/auth/pairing" `
  -ContentType "application/json" -Body (@{ ttlMs = 600000; label = $Label } | ConvertTo-Json)
if (-not $pair.inviteUrl) {
  throw "This server has no public/LAN address, so /api/auth/pairing returned no inviteUrl. Set OMB_PUBLIC_URL to a private http origin (for USB testing: http://127.0.0.1:$Port) or use the desktop app's Settings > Devices pairing screen."
}

Write-Host "Pairing code: $($pair.code) (one-time; expires $([DateTimeOffset]::FromUnixTimeMilliseconds($pair.expiresAt).LocalDateTime))"
Write-Host "Computer:     $($pair.serverName)"
Write-Host ""
Write-Host "Invite (treat as a secret; it is a one-time credential):"
Write-Host $pair.inviteUrl
Write-Host ""

$adb = if ($env:ANDROID_HOME -and (Test-Path (Join-Path $env:ANDROID_HOME "platform-tools\adb.exe"))) {
  Join-Path $env:ANDROID_HOME "platform-tools\adb.exe"
} elseif ($env:ANDROID_SDK_ROOT -and (Test-Path (Join-Path $env:ANDROID_SDK_ROOT "platform-tools\adb.exe"))) {
  Join-Path $env:ANDROID_SDK_ROOT "platform-tools\adb.exe"
} else {
  (Get-Command adb -ErrorAction Stop).Source
}

function Invoke-Adb([string[]]$Arguments) {
  if ($Device) { & $adb "-s" $Device @Arguments } else { & $adb @Arguments }
}

Invoke-Adb @("reverse", "tcp:$Port", "tcp:$Port") | Out-Host

if (-not $SkipLaunch) {
  Invoke-Adb @("shell", "input", "keyevent", "KEYCODE_WAKEUP") | Out-Null
  Invoke-Adb @("shell", "wm", "dismiss-keyguard") | Out-Null
  Invoke-Adb @("shell", "am start -a android.intent.action.VIEW -d '$($pair.inviteUrl)'") | Out-Host
  Write-Host "Confirm 'Pair with this computer' on the phone."
}

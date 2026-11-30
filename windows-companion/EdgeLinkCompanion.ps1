# EDGE LINK Windows Desktop Companion (v5.1.0)
# Graphite-themed native WinForms dashboard: UDP Discovery, Live Telemetry, Profiles M1-M6, Dock, Artemis, Diagnostics Export.
Add-Type -AssemblyName System.Windows.Forms
Add-Type -AssemblyName System.Drawing
[System.Windows.Forms.Application]::EnableVisualStyles()

$cfgPath = Join-Path $PSScriptRoot "companion.json"
$saved = @{ host = ""; port = 8765; token = "" }
if (Test-Path $cfgPath) {
  try {
    $j = Get-Content $cfgPath -Raw | ConvertFrom-Json
    if ($j.host) { $saved.host = [string]$j.host }
    if ($j.port) { $saved.port = [int]$j.port }
    if ($j.token) { $saved.token = [string]$j.token }
  } catch {}
}

$bgDark   = [System.Drawing.Color]::FromArgb(13, 17, 23)
$bgCard   = [System.Drawing.Color]::FromArgb(22, 27, 34)
$borderC  = [System.Drawing.Color]::FromArgb(48, 54, 61)
$fgMain   = [System.Drawing.Color]::FromArgb(230, 237, 243)
$fgMuted  = [System.Drawing.Color]::FromArgb(139, 148, 158)
$accent   = [System.Drawing.Color]::FromArgb(88, 166, 255)
$okCol    = [System.Drawing.Color]::FromArgb(63, 185, 80)
$amberCol = [System.Drawing.Color]::FromArgb(210, 153, 34)

$form = New-Object System.Windows.Forms.Form
$form.Text = "EDGE LINK — Windows Companion v5.1"
$form.Size = New-Object System.Drawing.Size(760, 520)
$form.StartPosition = "CenterScreen"
$form.BackColor = $bgDark
$form.ForeColor = $fgMain
$form.Font = New-Object System.Drawing.Font("Segoe UI", 9.5)

function New-CardLabel($x, $y, $w, $h, $txt, $color = $fgMain, $size = 9.5, $bold = $false) {
  $lbl = New-Object System.Windows.Forms.Label
  $lbl.Location = New-Object System.Drawing.Point($x, $y)
  $lbl.Size = New-Object System.Drawing.Size($w, $h)
  $lbl.Text = $txt
  $lbl.ForeColor = $color
  $style = if ($bold) { [System.Drawing.FontStyle]::Bold } else { [System.Drawing.FontStyle]::Regular }
  $lbl.Font = New-Object System.Drawing.Font("Consolas", $size, $style)
  return $lbl
}

function New-Btn($x, $y, $w, $h, $txt, $bg = $bgCard) {
  $b = New-Object System.Windows.Forms.Button
  $b.Location = New-Object System.Drawing.Point($x, $y)
  $b.Size = New-Object System.Drawing.Size($w, $h)
  $b.Text = $txt
  $b.FlatStyle = "Flat"
  $b.FlatAppearance.BorderColor = $borderC
  $b.BackColor = $bg
  $b.ForeColor = $fgMain
  return $b
}

# Connection strip
$txtIp = New-Object System.Windows.Forms.TextBox
$txtIp.Location = New-Object System.Drawing.Point(16, 16); $txtIp.Size = New-Object System.Drawing.Size(150, 25)
$txtIp.BackColor = $bgCard; $txtIp.ForeColor = $fgMain; $txtIp.BorderStyle = "FixedSingle"; $txtIp.Text = $saved.host

$txtTok = New-Object System.Windows.Forms.TextBox
$txtTok.Location = New-Object System.Drawing.Point(174, 16); $txtTok.Size = New-Object System.Drawing.Size(260, 25)
$txtTok.BackColor = $bgCard; $txtTok.ForeColor = $fgMain; $txtTok.BorderStyle = "FixedSingle"; $txtTok.Text = $saved.token

$btnDiscover = New-Btn 444 15 110 27 "Найти (UDP)"
$btnConnect  = New-Btn 562 15 170 27 "Подключить / Опрос" ([System.Drawing.Color]::FromArgb(31, 66, 108))

# Telemetry panel
$lblConnState = New-CardLabel 16 54 715 22 "Статус: не подключено" $amberCol 10 $true
$lblBat       = New-CardLabel 16 84 350 28 "Батарея: --% · -- °C · -- А" $fgMain 11 $true
$lblPwr       = New-CardLabel 375 84 355 28 "Питание: -- · VBUS --" $fgMain 10.5 $false
$lblSoc       = New-CardLabel 16 118 350 26 "SoC / Wi-Fi: --" $fgMuted 9.5 $false
$lblHal       = New-CardLabel 375 118 355 26 "HAL: --" $okCol 9.5 $false

# Profiles M1..M6 + Dock + Streaming actions
$btnM1 = New-Btn 16 160 112 34 "M1 Монитор"
$btnM2 = New-Btn 136 160 112 34 "M2 Игры"
$btnM3 = New-Btn 256 160 112 34 "M3 В дорогу"
$btnM4 = New-Btn 376 160 112 34 "M4 YouTube"
$btnM5 = New-Btn 496 160 112 34 "M5 Ночь"
$btnM6 = New-Btn 616 160 112 34 "M6 Читалка"

$btnDockOn  = New-Btn 16 206 170 34 "Док-режим ВКЛ"
$btnDockOff = New-Btn 194 206 170 34 "Док-режим ВЫКЛ"
$btnArtemis = New-Btn 372 206 170 34 "Запустить Artemis"
$btnDiag    = New-Btn 550 206 178 34 "Экспорт диагностики"

$txtLog = New-Object System.Windows.Forms.TextBox
$txtLog.Location = New-Object System.Drawing.Point(16, 254)
$txtLog.Size = New-Object System.Drawing.Size(714, 212)
$txtLog.Multiline = $true; $txtLog.ReadOnly = $true; $txtLog.ScrollBars = "Vertical"
$txtLog.BackColor = $bgCard; $txtLog.ForeColor = $fgMuted
$txtLog.Font = New-Object System.Drawing.Font("Consolas", 9)

$form.Controls.AddRange(@($txtIp,$txtTok,$btnDiscover,$btnConnect,$lblConnState,$lblBat,$lblPwr,$lblSoc,$lblHal,
  $btnM1,$btnM2,$btnM3,$btnM4,$btnM5,$btnM6,$btnDockOn,$btnDockOff,$btnArtemis,$btnDiag,$txtLog))

function Call-EdgeApi($method, $path, $body = "") {
  $ip = $txtIp.Text.Trim()
  $tok = $txtTok.Text.Trim()
  if (-not $ip) { throw "Укажите IP планшета" }
  $uri = "http://${ip}:8765${path}"
  $hdr = @{ "X-Edge-Token" = $tok }
  if ($method -eq "POST") {
    return Invoke-RestMethod -Method Post -Uri $uri -Headers $hdr -Body $body -ContentType "application/json; charset=utf-8" -TimeoutSec 6
  } else {
    return Invoke-RestMethod -Method Get -Uri $uri -Headers $hdr -TimeoutSec 5
  }
}

function Refresh-Telemetry {
  try {
    $d = Call-EdgeApi "GET" "/api/v1/status"
    $lblConnState.Text = "ПОДКЛЮЧЕНО: $($d.device_model) · FW $($d.firmware_id) · Профиль: $($d.preset)"
    $lblConnState.ForeColor = $okCol
    $batC = [math]::Round(($d.temp_d / 10.0), 1)
    $apC  = [math]::Round(($d.ap_temp_d / 10.0), 1)
    $amp  = [math]::Round(($d.ibat_ua / 1000000.0), 2)
    $lblBat.Text = "$($d.cap)% · BAT ${batC}°C / AP ${apC}°C · ${amp} А"
    $lblPwr.Text = "Hold=$($d.hold_active) · Bypass=$($d.bypass_force) · Limit=$($d.stop_pct)% ($($d.hold_mode))"
    $lblSoc.Text = "SoC: $($d.perf_mode) · Wi-Fi LL: $($d.wifi_ll) · Dock: $($d.dock_on) ($($d.dock_role))"
    $lblHal.Text = "HAL: $($d.adapter_id) ($($d.adapter_compat))"
  } catch {
    $lblConnState.Text = "Ошибка связи: $($_.Exception.Message)"
    $lblConnState.ForeColor = $amberCol
  }
}

function Save-Cfg {
  @{ host = $txtIp.Text.Trim(); port = 8765; token = $txtTok.Text.Trim() } | ConvertTo-Json | Set-Content $cfgPath -Encoding UTF8
}

$btnDiscover.Add_Click({
  try {
    $raw = & (Join-Path $PSScriptRoot "edge-link.ps1") -Action discover
    $arr = $raw | ConvertFrom-Json
    $first = if ($arr -is [System.Array]) { $arr[0] } else { $arr }
    if ($first -and $first.ip) {
      $txtIp.Text = $first.ip
      $txtLog.AppendText("Найден планшет: $($first.model) @ $($first.ip):$($first.port)`r`n")
    } else {
      $txtLog.AppendText("Устройства EDGE LINK в локальной сети не ответили`r`n")
    }
  } catch {
    $txtLog.AppendText("Ошибка discovery: $($_.Exception.Message)`r`n")
  }
})

$btnConnect.Add_Click({ Save-Cfg; Refresh-Telemetry })
$btnM1.Add_Click({ Call-EdgeApi "POST" "/api/v1/profile" '{"id":"monitor"}' | Out-Null; Refresh-Telemetry })
$btnM2.Add_Click({ Call-EdgeApi "POST" "/api/v1/profile" '{"id":"gaming"}' | Out-Null; Refresh-Telemetry })
$btnM3.Add_Click({ Call-EdgeApi "POST" "/api/v1/profile" '{"id":"travel"}' | Out-Null; Refresh-Telemetry })
$btnM4.Add_Click({ Call-EdgeApi "POST" "/api/v1/profile" '{"id":"media"}' | Out-Null; Refresh-Telemetry })
$btnM5.Add_Click({ Call-EdgeApi "POST" "/api/v1/profile" '{"id":"night"}' | Out-Null; Refresh-Telemetry })
$btnM6.Add_Click({ Call-EdgeApi "POST" "/api/v1/profile" '{"id":"reader"}' | Out-Null; Refresh-Telemetry })
$btnDockOn.Add_Click({ Call-EdgeApi "POST" "/api/v1/dock" '{"enable":true,"role":"monitor","autoOnUsb":false}' | Out-Null; Refresh-Telemetry })
$btnDockOff.Add_Click({ Call-EdgeApi "POST" "/api/v1/dock" '{"enable":false,"role":"monitor","autoOnUsb":false}' | Out-Null; Refresh-Telemetry })
$btnArtemis.Add_Click({ $r = Call-EdgeApi "POST" "/api/v1/launch" '{"target":"artemis"}'; $txtLog.AppendText("Artemis: $($r | ConvertTo-Json -Compress)`r`n") })
$btnDiag.Add_Click({
  try {
    $diag = Call-EdgeApi "GET" "/api/v1/diagnostics"
    $out = Join-Path $PSScriptRoot ("edge_diag_" + (Get-Date -Format "yyyyMMdd_HHmmss") + ".json")
    $diag | ConvertTo-Json -Depth 6 | Set-Content $out -Encoding UTF8
    $txtLog.AppendText("Экспорт диагностики сохранён: $out`r`n")
  } catch {
    $txtLog.AppendText("Ошибка экспорта: $($_.Exception.Message)`r`n")
  }
})

$timer = New-Object System.Windows.Forms.Timer
$timer.Interval = 3000
$timer.Add_Tick({ if ($txtIp.Text.Trim() -and $txtTok.Text.Trim()) { Refresh-Telemetry } })
$timer.Start()

[void]$form.ShowDialog()

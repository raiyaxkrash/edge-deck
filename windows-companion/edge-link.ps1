<#
.SYNOPSIS
  EDGE LINK Windows CLI Companion (Phase 6 — v5.1.0).
.DESCRIPTION
  Communicates with EdgeDeck EdgeLinkService HTTP API (:8765) using pairing token
  or discovers tablets on LAN via UDP :8766 (EDGE_DISCOVER_V1).
.EXAMPLE
  .\edge-link.ps1 -Action discover
  .\edge-link.ps1 -HostIp 192.168.31.34 -Token <token> -Action status
  .\edge-link.ps1 -HostIp 192.168.31.34 -Token <token> -Action apply -Arg monitor
#>
param(
  [string]$HostIp = "",
  [int]$Port = 8765,
  [string]$Token = $env:EDGE_LINK_TOKEN,
  [ValidateSet("discover","health","status","load","recorder","profiles","apply","dock-on","dock-off","stream-probe","launch-artemis","export-diag")]
  [string]$Action = "discover",
  [string]$Arg = "",
  [string]$OutFile = ""
)

$ErrorActionPreference = "Stop"

function Invoke-EdgeDiscover {
  param([int]$TimeoutMs = 1800)
  $udp = New-Object System.Net.Sockets.UdpClient
  $udp.EnableBroadcast = $true
  $udp.Client.ReceiveTimeout = $TimeoutMs
  $bytes = [Text.Encoding]::UTF8.GetBytes("EDGE_DISCOVER_V1")

  $targets = @([System.Net.IPAddress]::Broadcast)
  try {
    foreach ($ni in [System.Net.NetworkInformation.NetworkInterface]::GetAllNetworkInterfaces()) {
      if ($ni.OperationalStatus -ne "Up" -or $ni.NetworkInterfaceType -eq "Loopback") { continue }
      foreach ($ua in $ni.GetIPProperties().UnicastAddresses) {
        if ($ua.Address.AddressFamily -eq [System.Net.Sockets.AddressFamily]::InterNetwork) {
          $ipBytes = $ua.Address.GetAddressBytes()
          $maskBytes = $ua.IPv4Mask.GetAddressBytes()
          $bcast = New-Object byte[] 4
          for ($k = 0; $k -lt 4; $k++) { $bcast[$k] = [byte]($ipBytes[$k] -bor (-bnot $maskBytes[$k] -band 0xFF)) }
          $targets += (New-Object System.Net.IPAddress(,$bcast))
        }
      }
    }
  } catch {}

  foreach ($t in ($targets | Select-Object -Unique)) {
    try {
      $ep = New-Object System.Net.IPEndPoint($t, 8766)
      [void]$udp.Send($bytes, $bytes.Length, $ep)
    } catch {}
  }

  $found = @()
  $sw = [Diagnostics.Stopwatch]::StartNew()
  while ($sw.ElapsedMilliseconds -lt $TimeoutMs) {
    try {
      $remote = New-Object System.Net.IPEndPoint([System.Net.IPAddress]::Any, 0)
      $rx = $udp.Receive([ref]$remote)
      $txt = [Text.Encoding]::UTF8.GetString($rx)
      $obj = $txt | ConvertFrom-Json
      if (-not $obj.ip) { $obj | Add-Member -NotePropertyName "ip" -NotePropertyValue $remote.Address.ToString() -Force }
      if (-not ($found | Where-Object { $_.ip -eq $obj.ip -and $_.port -eq $obj.port })) {
        $found += $obj
      }
    } catch {
      break
    }
  }
  $udp.Close()
  return $found
}

function Invoke-EdgeApi {
  param([string]$Method, [string]$Path, [string]$Body = "")
  if ([string]::IsNullOrWhiteSpace($HostIp)) {
    throw "HostIp is required (run -Action discover first)"
  }
  $uri = "http://${HostIp}:${Port}${Path}"
  $headers = @{}
  if (-not [string]::IsNullOrWhiteSpace($Token)) {
    $headers["X-Edge-Token"] = $Token.Trim()
  }
  if ($Method -eq "POST") {
    return Invoke-RestMethod -Method Post -Uri $uri -Headers $headers -Body $Body -ContentType "application/json; charset=utf-8" -TimeoutSec 12
  } else {
    return Invoke-RestMethod -Method Get -Uri $uri -Headers $headers -TimeoutSec 10
  }
}

if ($Action -eq "discover") {
  $list = Invoke-EdgeDiscover
  $list | ConvertTo-Json -Depth 4
  exit 0
}

$res = switch ($Action) {
  "health"         { Invoke-EdgeApi -Method GET -Path "/api/v1/health" }
  "status"         { Invoke-EdgeApi -Method GET -Path "/api/v1/status" }
  "load"           { Invoke-EdgeApi -Method GET -Path "/api/v1/load" }
  "recorder"       { $w = if ($Arg) { $Arg } else { "3600" }; Invoke-EdgeApi -Method GET -Path "/api/v1/recorder?window=$w" }
  "profiles"       { Invoke-EdgeApi -Method GET -Path "/api/v1/profiles" }
  "apply"          { $id = if ($Arg) { $Arg } else { "monitor" }; Invoke-EdgeApi -Method POST -Path "/api/v1/profile" -Body (@{ id = $id } | ConvertTo-Json -Compress) }
  "dock-on"        { $r = if ($Arg) { $Arg } else { "monitor" }; Invoke-EdgeApi -Method POST -Path "/api/v1/dock" -Body (@{ enable = $true; role = $r; autoOnUsb = $false } | ConvertTo-Json -Compress) }
  "dock-off"       { Invoke-EdgeApi -Method POST -Path "/api/v1/dock" -Body '{"enable":false,"role":"monitor","autoOnUsb":false}' }
  "stream-probe"   { $t = if ($Arg) { $Arg } else { "" }; Invoke-EdgeApi -Method POST -Path "/api/v1/stream-probe" -Body (@{ targetIp = $t } | ConvertTo-Json -Compress) }
  "launch-artemis" { Invoke-EdgeApi -Method POST -Path "/api/v1/launch" -Body '{"target":"artemis"}' }
  "export-diag"    { Invoke-EdgeApi -Method GET -Path "/api/v1/diagnostics" }
}

$json = $res | ConvertTo-Json -Depth 6
if ($OutFile) {
  [IO.File]::WriteAllText($OutFile, $json, (New-Object System.Text.UTF8Encoding $false))
  Write-Output "SAVED_DIAGNOSTICS: $OutFile"
} else {
  Write-Output $json
}

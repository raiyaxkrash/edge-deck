$ErrorActionPreference = "Stop"
$proj = $PSScriptRoot
$stage = Join-Path $proj "build\magisk_stage"
if (Test-Path $stage) { Remove-Item -Recurse -Force $stage }
New-Item -ItemType Directory -Force -Path "$stage\tools", "$stage\META-INF\com\google\android" | Out-Null

Copy-Item "$proj\magisk-module\module.prop" "$stage\module.prop"
Copy-Item "$proj\magisk-module\customize.sh" "$stage\customize.sh"
Copy-Item "$proj\magisk-module\service.sh" "$stage\service.sh"
Copy-Item "$proj\magisk-module\uninstall.sh" "$stage\uninstall.sh"
Copy-Item "$proj\scripts\digma-ctrl" "$stage\tools\digma-ctrl"
Copy-Item "$proj\scripts\charge-limit-loop.sh" "$stage\tools\charge-limit-loop.sh"
Copy-Item "$proj\scripts\98-digma-charge-limit.sh" "$stage\tools\98-digma-charge-limit.sh"
Copy-Item "$proj\scripts\99-digma-optimize.sh" "$stage\tools\99-digma-optimize.sh"

$updater = @'
#!/sbin/sh
umask 022
echo "Please install Edge Deck via Magisk/KernelSU/APatch app"
exit 1
'@
[System.IO.File]::WriteAllText("$stage\META-INF\com\google\android\update-binary", ($updater -replace "`r`n","`n"))
[System.IO.File]::WriteAllText("$stage\META-INF\com\google\android\updater-script", "#MAGISK`n")

$outZip = Join-Path $proj "build\EdgeDeck-Magisk-v5.0.0.zip"
if (Test-Path $outZip) { Remove-Item -Force $outZip }
$7z = "C:\Program Files\7-Zip\7z.exe"
if (Test-Path $7z) {
  Push-Location $stage
  & $7z a -tzip $outZip * | Select-Object -Last 3
  Pop-Location
  if ($LASTEXITCODE -ne 0) { throw "7z failed" }
} else {
  Compress-Archive -Path "$stage\*" -DestinationPath $outZip
}
Write-Output "MAGISK_MODULE_BUILT: $outZip"

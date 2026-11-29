param(
    [Parameter(Mandatory = $true)]
    [ValidateSet("monitor-on", "travel-mode", "charge-80", "charge-100", "status", "rollback-all")]
    [string]$Action,
    [string]$Device = ""
)

$adb = "C:\Users\raiyax\Downloads\platform-tools\adb.exe"
$ErrorActionPreference = "Continue"

function Get-TargetArgs {
    if ($Device) { return @("-s", $Device) }
    $lines = @(& $adb devices | Select-Object -Skip 1 | Where-Object { $_ -match "\sdevice$" })
    if ($lines.Count -eq 0) {
        & $adb connect 192.168.31.34:5555 2>$null | Out-Null
        $lines = @(& $adb devices | Select-Object -Skip 1 | Where-Object { $_ -match "\sdevice$" })
    }
    if ($lines.Count -eq 0) {
        Write-Host ""
        Write-Host "[!] Планшет не найден по ADB." -ForegroundColor Yellow
        Write-Host "    Включите тумблер 'Wi-Fi ADB' в Edge Deck или подключите USB-кабель." -ForegroundColor Gray
        exit 1
    }
    $firstId = ($lines[0].Trim() -split "\s+")[0]
    Write-Host "[OK] Подключён планшет: $firstId" -ForegroundColor Green
    return @("-s", $firstId)
}

$tArgs = Get-TargetArgs

switch ($Action) {
    "monitor-on" {
        Write-Host "`n>>> Включаю режим ВТОРОЙ МОНИТОР (экран не гаснет + лимит зарядки 80%)..." -ForegroundColor Cyan
        & $adb @tArgs shell "su -c '/data/adb/digma-tools/digma-ctrl monitor on'"

        Write-Host "`n>>> Пробрасываю USB-туннель (adb reverse) для Apollo / Moonlight..." -ForegroundColor Cyan
        foreach ($port in @(47984, 47989, 48010)) {
            & $adb @tArgs reverse "tcp:$port" "tcp:$port" | Out-Null
        }
        Write-Host "    Туннель открыт (в Artemis можно добавить хост 127.0.0.1 по USB или IP ПК по Wi-Fi)." -ForegroundColor Gray

        Write-Host "`n>>> Запускаю Artemis на планшете..." -ForegroundColor Cyan
        & $adb @tArgs shell "monkey -p com.limelight.noir -c android.intent.category.LAUNCHER 1 >/dev/null 2>&1 || monkey -p com.limelight -c android.intent.category.LAUNCHER 1 >/dev/null 2>&1"

        Write-Host ""
        & $adb @tArgs shell "su -c '/data/adb/digma-tools/digma-ctrl status'"
    }
    "travel-mode" {
        Write-Host "`n>>> Откат в режим В ДОРОГУ (обычный планшет + зарядка до 100%)..." -ForegroundColor Cyan
        & $adb @tArgs reverse --remove-all 2>$null | Out-Null
        & $adb @tArgs shell "su -c '/data/adb/digma-tools/digma-ctrl monitor off'"
        Write-Host ""
        & $adb @tArgs shell "su -c '/data/adb/digma-tools/digma-ctrl status'"
    }
    "charge-80" {
        Write-Host "`n>>> Включаю аппаратный лимит зарядки 80% (возобновление при 70%)..." -ForegroundColor Cyan
        & $adb @tArgs shell "su -c '/data/adb/digma-tools/digma-ctrl charge on 80 70'"
        Write-Host ""
        & $adb @tArgs shell "su -c '/data/adb/digma-tools/digma-ctrl status'"
    }
    "charge-100" {
        Write-Host "`n>>> Отключаю лимит зарядки (разрешён полный заряд до 100%)..." -ForegroundColor Cyan
        & $adb @tArgs shell "su -c '/data/adb/digma-tools/digma-ctrl charge off'"
        Write-Host ""
        & $adb @tArgs shell "su -c '/data/adb/digma-tools/digma-ctrl status'"
    }
    "status" {
        Write-Host "`n=== ТЕКУЩИЙ СТАТУС ПЛАНШЕТА ===" -ForegroundColor Cyan
        & $adb @tArgs shell "su -c '/data/adb/digma-tools/digma-ctrl status'"
    }
    "rollback-all" {
        Write-Host "`n>>> Полный откат: удаляю демон лимита зарядки и возвращаю стоковые настройки..." -ForegroundColor Yellow
        & $adb @tArgs reverse --remove-all 2>$null | Out-Null
        & $adb @tArgs shell "su -c '/data/adb/digma-tools/digma-ctrl rollback-all'"
    }
}

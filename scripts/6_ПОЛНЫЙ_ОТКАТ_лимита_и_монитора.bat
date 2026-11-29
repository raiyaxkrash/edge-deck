@echo off
chcp 65001 >nul
powershell -ExecutionPolicy Bypass -File "%~dp0digma.ps1" -Action rollback-all
pause

@echo off
setlocal
chcp 65001 >nul
set "SCRIPT=%~dp0scripts\setup-ide.ps1"
if not exist "%SCRIPT%" (
    echo Installer script not found. Pull the entire project first.
    set "RESULT=1"
    goto :finish
)
powershell.exe -NoProfile -ExecutionPolicy Bypass -File "%SCRIPT%" -Apply %*
set "RESULT=%ERRORLEVEL%"
:finish
if "%RESULT%"=="0" (
    echo Done. Open IntelliJ and select your TODO filter.
) else (
    echo Installation failed. See the message above. Close IntelliJ and retry if needed.
)
if not defined MYCHEONGYAK_INSTALL_NO_PAUSE pause
exit /b %RESULT%

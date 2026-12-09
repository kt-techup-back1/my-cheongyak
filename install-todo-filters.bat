@echo off
setlocal
chcp 65001 >nul
set "PYTHONUTF8=1"
set "PYTHONIOENCODING=utf-8"
set "SCRIPT=%~dp0scripts\setup-ide.py"
if not exist "%SCRIPT%" (
    echo Installer script not found. Pull the entire project first.
    set "RESULT=1"
    goto :finish
)
py -3 -c "import sys; sys.exit(sys.version_info < (3, 9))" >nul 2>&1
if not errorlevel 1 (
    py -3 "%SCRIPT%" --apply %*
    goto :result
)
python -c "import sys; sys.exit(sys.version_info < (3, 9))" >nul 2>&1
if not errorlevel 1 (
    python "%SCRIPT%" --apply %*
    goto :result
)
echo Python 3.9 or newer is required. Install Python and try again.
set "RESULT=1"
goto :finish

:result
set "RESULT=%ERRORLEVEL%"
:finish
if "%RESULT%"=="0" (
    echo Done. Open IntelliJ and select your TODO filter.
) else (
    echo Installation failed. See the message above. Close IntelliJ and retry if needed.
)
if not defined MYCHEONGYAK_INSTALL_NO_PAUSE pause
exit /b %RESULT%

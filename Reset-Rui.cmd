@echo off
setlocal
python -B "%~dp0RuiDemo\reset.py"
set "result=%errorlevel%"
pause
exit /b %result%

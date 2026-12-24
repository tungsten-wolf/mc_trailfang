@echo off
setlocal
pushd "%~dp0" || exit /b 1
python -X utf8 -B watch.py %*
set "rc=%errorlevel%"
popd
if not "%rc%"=="0" pause
exit /b %rc%

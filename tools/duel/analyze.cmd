@echo off
setlocal
pushd "%~dp0" || exit /b 1
python -X utf8 -B pressure.py --detail %*
set "rc=%errorlevel%"
popd
pause
exit /b %rc%

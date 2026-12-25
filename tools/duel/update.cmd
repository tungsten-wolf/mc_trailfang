@echo off
setlocal
pushd "%~dp0" || exit /b 1
python -X utf8 -B duel.py update %*
set "rc=%errorlevel%"
popd
pause
exit /b %rc%

@echo off
setlocal

set STARTDIR=%~dp0

call "%STARTDIR%\dbxtune.bat" sqlwc %*
exit /b %ERRORLEVEL%

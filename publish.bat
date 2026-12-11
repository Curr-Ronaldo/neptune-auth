@echo off
setlocal
cd /d "%~dp0"
echo.
echo   ============================================
echo      上传客户端 exe 到 Gitee Releases
echo   ============================================
echo.
if not "%~1"=="" (
    python "tools\publish_exe.py" %*
) else (
    set "ver="
    set /p "ver=  版本号（如 1.1.0，直接回车取消）："
    if "%ver%"=="" goto :eof
    python "tools\publish_exe.py" %ver%
)
echo.
pause

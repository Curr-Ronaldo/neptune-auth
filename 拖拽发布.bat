@echo off
chcp 936 >nul
setlocal
cd /d "%~dp0"
echo.
echo   ============================================
echo       Neptune 客户端发版（拖 exe 到本 bat 上）
echo       自动清理旧版本：保留最近10个客户端版本，依赖库 libs-v1 保留
echo   ============================================
echo.
if "%~1"=="" (
    set "src="
    set /p "src=把 Neptune.exe 拖进来后回车（直接回车取消）："
    if not defined src goto :finish
    setlocal enabledelayedexpansion
    set "src=!src:"=!"
    python "拖拽发客户端版本.py" "!src!" --no-pause & rem
    endlocal
) else (
    python "拖拽发客户端版本.py" "%~1" %2 %3 %4 %5 --no-pause
)
:finish
echo.
echo   ---- 已结束，按任意键关闭 ----
pause >nul
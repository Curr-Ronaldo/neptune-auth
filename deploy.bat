@echo off
setlocal EnableDelayedExpansion
cd /d "%~dp0"

REM ============================================================
REM  Neptune 验证系统 —— 发布工具（双击即用）
REM  本文件必须保存为 GBK/ANSI 编码，否则 cmd 中文会拆行报错
REM  参数用法：deploy.bat all|app|panel|fast|rollback|status|gitee|latest|glatest
REM ============================================================

if /i "%~2"=="--skip-build" set "SKIP=--skip-build"

if /i "%~1"=="all"      goto :do_all
if /i "%~1"=="1"        goto :do_all
if /i "%~1"=="app"      goto :do_app
if /i "%~1"=="2"        goto :do_app
if /i "%~1"=="panel"    goto :do_panel
if /i "%~1"=="3"        goto :do_panel
if /i "%~1"=="fast"     goto :do_fast
if /i "%~1"=="4"        goto :do_fast
if /i "%~1"=="rollback" goto :do_rollback
if /i "%~1"=="5"        goto :do_rollback
if /i "%~1"=="status"   goto :do_status
if /i "%~1"=="6"        goto :do_status
if /i "%~1"=="gitee"    goto :do_gitee
if /i "%~1"=="7"        goto :do_gitee
if /i "%~1"=="latest"   goto :do_latest
if /i "%~1"=="8"        goto :do_latest
if /i "%~1"=="glatest"  goto :do_glatest
if /i "%~1"=="9"        goto :do_glatest
if not "%~1"==""        echo 未知参数：%~1 & goto :menu

:menu
cls
echo.
echo   ============================================
echo       Neptune 验证系统  ·  发布工具
echo   ============================================
echo.
echo     1  全量发布     - 构建后端 + 前端，直接上传发布
echo     2  只发后端     - 改了 Java
echo     3  只发前端     - 改了 Vue
echo     4  快速全量     - 复用现有构建产物，最快
echo     5  回滚上一版   - 出问题时用
echo     6  查看状态     - 当前版本 / 服务 / 健康检查
echo     7  发布到 Gitee - 构建并上传，再由服务器拉取部署
echo     8  部署最新版   - 服务器自动解析 Gitee 最新 release
echo     9  查看最新版   - 只看 Gitee 最新 tag 与附件
echo     0  退出
echo.
set "pick="
set /p "pick=  请选择 [0-9]: "
echo.
if "%pick%"=="1" goto :do_all
if "%pick%"=="2" goto :do_app
if "%pick%"=="3" goto :do_panel
if "%pick%"=="4" goto :do_fast
if "%pick%"=="5" goto :do_rollback
if "%pick%"=="6" goto :do_status
if "%pick%"=="7" goto :do_gitee
if "%pick%"=="8" goto :do_latest
if "%pick%"=="9" goto :do_glatest
if "%pick%"=="0" exit /b 0
echo   输入无效，请重新选择。
timeout /t 2 >nul
goto :menu

:do_all
echo   [执行] 全量发布（构建后端 + 前端）...
python "tools\deploy_remote.py" all %SKIP%
goto :finish

:do_app
echo   [执行] 只发后端...
python "tools\deploy_remote.py" app %SKIP%
goto :finish

:do_panel
echo   [执行] 只发前端...
python "tools\deploy_remote.py" panel %SKIP%
goto :finish

:do_fast
echo   [执行] 快速全量（复用现有产物）...
python "tools\deploy_remote.py" all --skip-build
goto :finish

:do_rollback
echo   [执行] 回滚到上一个可用版本...
python "tools\deploy_remote.py" rollback
goto :finish

:do_status
echo   [执行] 服务器状态...
python "tools\deploy_remote.py" status
goto :finish

:do_gitee
echo   [执行] 构建并发布到 Gitee，然后服务器拉取部署...
python "tools\gitee_release.py" upload %SKIP%
goto :finish

:do_latest
echo   [执行] 部署 Gitee 最新版...
python "tools\gitee_release.py" deploy-latest
goto :finish

:do_glatest
echo   [执行] 查看 Gitee 最新版...
python "tools\gitee_release.py" latest
goto :finish

:finish
echo.
if errorlevel 1 (
    echo   [失败] 上面有错误信息；若线上异常请选择 5 回滚
) else (
    echo   [完成]
)
echo.
if "%~1"=="" pause
exit /b %errorlevel%

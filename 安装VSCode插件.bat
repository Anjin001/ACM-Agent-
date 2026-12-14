@echo off
chcp 65001 >nul
cd /d "%~dp0"
echo [循练 ACM] 正在打包并安装 VS Code 扩展（与毛怪桌宠联动）...
powershell -NoProfile -ExecutionPolicy Bypass -File "%~dp0scripts\PackVsix.ps1"
if errorlevel 1 (
  echo 打包失败，请检查上方错误信息。
  pause
  exit /b 1
)
set "VSIX=%~dp0ide-vscode\xunlian-acm-ide-0.1.0.vsix"
where code >nul 2>nul
if errorlevel 1 (
  echo 未在 PATH 中找到 code 命令，请打开 VS Code -> 扩展 -> 右上角「...」->「从 VSIX 安装...」，选择：
  echo %VSIX%
  pause
  exit /b 1
)
call code --install-extension "%VSIX%" --force
if errorlevel 1 (
  echo 自动安装失败，请在 VS Code 中手动选择 VSIX 安装：%VSIX%
  pause
  exit /b 1
)
echo.
echo [成功] 循练 ACM VS Code 插件已安装完成！
echo 接下来：
echo   1. 双击「启动桌面客户端.bat」启动循练主程序与毛怪桌宠；
echo   2. 打开 VS Code，点击左侧栏「循练 ACM」图标即可查看训练题并写 C++；
echo   3. 写完直接点击右下角「毛怪桌宠」上的「🚀 提交」！
pause

@echo off
chcp 65001 >nul
cd /d "%~dp0"
echo [循练 ACM] 正在打包并安装 VS Code 扩展（与毛怪桌宠联动）...
powershell -NoProfile -ExecutionPolicy Bypass -File "%~dp0scripts\PackVsix.ps1" -Install
if errorlevel 1 (
  echo 打包或安装失败，请检查上方提示。
  pause
  exit /b 1
)
echo.
echo [成功] 循练 ACM VS Code 插件已安装完成！
echo 如已打开编辑器，请先保存工作并重新加载 VS Code 窗口。
echo 接下来：
echo   1. 双击「启动桌面客户端.bat」启动循练主程序与毛怪桌宠；
echo   2. 打开 VS Code，点击左侧栏「循练 ACM」图标即可查看训练题并写 C++；
echo   3. 写完直接点击右下角「毛怪桌宠」上的「🚀 提交」！
pause

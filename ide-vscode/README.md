# 循练 ACM · VS Code 扩展（与毛怪桌宠联动）

在 VS Code 中直接浏览循练本周训练计划与题面，生成 C++20 模板，写完直接点击桌面右下角「毛怪桌宠」上的 **🚀 提交** 按钮，自动完成：

1. 自动保存未保存的 C++ 文件；
2. 本地 `g++ -std=gnu++20` 编译并运行全部官方样例；
3. 调用后端静态防罚时代码审查（`int` 溢出、`endl`、`memset` 等）；
4. 本地通过后，一键呼出内置 **Codeforces / 洛谷** 助交窗口自动填入 C++ 代码并实时追踪判题结果（AC 后毛怪自动放绿气球并同步完成本周计划）。

## 安装方式

1. 双击根目录的 `安装VSCode插件.bat`，或在命令行运行：
   ```powershell
   code --install-extension .\ide-vscode\xunlian-acm-ide-0.1.0.vsix --force
   ```
2. 启动 `启动桌面客户端.bat`，打开 VS Code，点击左侧活动栏的「循练 ACM」图标即可开始！

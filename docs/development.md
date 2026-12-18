# 循练开发与测试手册

[返回使用说明](../README.md) · [执行回归测试](#执行回归测试) · [接口索引](#接口索引) · [数据库与迁移](#数据库与迁移) · [更新题库](#更新题库)

下文的命令均从仓库根目录的 Windows PowerShell 执行。初次使用建议先阅读 [第一次训练](../README.md#第一次训练)。

## 从哪里开始读代码

| 目录 | 负责的工作 | 调试时先看 |
| --- | --- | --- |
| [frontend](../frontend/) | Vue 3、TypeScript、Vite。导航、训练工作台、对话、记忆、题库和画像 | [App.vue](../frontend/src/App.vue) 和 [组件](../frontend/src/components/) |
| [backend](../backend/) | Spring Boot、Java 17、JdbcTemplate。训练数据、计划、CF 同步、模型调用和证据分析 | [控制器和服务](../backend/src/main/java/cn/xunlian/)、[后端测试](../backend/src/test/java/cn/xunlian/) |
| [desktop](../desktop/) | Electron 主进程、桌宠、编译与运行、编辑器连接和原站助交 | [main.js](../desktop/main.js)、[oj-submitter.js](../desktop/oj-submitter.js)、[桌面集成说明](desktop-integration.md) |
| [ide-vscode](../ide-vscode/) | 侧栏、工作区、模板、当前文件与保存回执 | [扩展说明](../ide-vscode/README.md)、[VS Code 联动验收](自动错因分析.md#可重复的-vs-code-联动测试) |
| [code-review](../code-review/) | 可独立启动的本地代码记忆工具 | [单独启动方法和数据路径](../code-review/README.md) |
| [scripts](../scripts/) | 启动、构建、测试、题库导入、Docker 对拍镜像、扩展打包 | [构建脚本](../scripts/Build.ps1)、[工具链检测](../scripts/Tools.ps1) |

## 构建和启动

使用 JDK 17、Node.js 22.12 或更高版本与 npm。项目脚本可以准备 Maven 3.9.11，工具缓存默认在 `~/.cache/acm-coach-tools/`。首次构建会下载依赖。前端先做类型检查和生产构建，后端再用 Maven 执行 `clean verify`，将静态资源打入 `backend/target/acm-coach.jar`。

```powershell
powershell -NoProfile -ExecutionPolicy Bypass -File .\scripts\Build.ps1
powershell -NoProfile -ExecutionPolicy Bypass -File .\scripts\Start.ps1
```

第二条命令会占用终端，按 `Ctrl+C` 退出。启动脚本会检查是否需要重建。网页版后端默认监听 `127.0.0.1:18080`，桌面版用 [StartDesktop.ps1](../scripts/StartDesktop.ps1)，默认端口 `18082`。端口冲突时，可在新终端先设 `$env:XUNLIAN_PORT = '18973'` 再启动。保持 `SERVER_ADDRESS` 为本机回环地址，本地目录读取、桌面桥接和运行代码都面向单机使用。

修改 Vue 组件时，可以分两个终端运行开发服务。下面的 `mvn` 需要在 PATH 中。直接从 `backend/` 启动时，默认的相对数据路径也跟着移到 `backend/data/`。

```powershell
# 终端一
Set-Location .\backend
mvn spring-boot:run

# 终端二，从仓库根目录执行
npm --prefix frontend ci
npm --prefix frontend run dev
```

按 Vite 给出的地址打开页面，默认代理把 `/api` 转发到 `127.0.0.1:18080`。后端换端口时相应检查 [Vite 配置](../frontend/vite.config.ts)。模型可通过个人设置配置，也可在进程环境提供 `AI_BASE_URL`、`AI_MODEL` 和 `AI_API_KEY`。不要把真实密钥放入仓库或测试记录。

## 执行回归测试

### 用独立目录启动测试服务

冒烟脚本和浏览器测试会创建账号、修改计划、写入复盘。请先完成构建，再用一个新终端启动临时实例。以下命令清除该终端继承的数据库和模型配置，限制服务只监听本机。测试后按 `Ctrl+C`，控制台打印的临时目录可用于排查失败。

```powershell
$jar = (Resolve-Path '.\backend\target\acm-coach.jar').Path
$qa = Join-Path ([IO.Path]::GetTempPath()) ('xunlian-test-' + [guid]::NewGuid().ToString('N'))
New-Item -ItemType Directory -Path $qa
$env:SPRING_APPLICATION_JSON = $null
$env:AI_BASE_URL = $null
$env:AI_MODEL = $null
$env:AI_API_KEY = $null
$env:DB_USER = $null
$env:DB_PASSWORD = $null
$env:DB_URL = 'jdbc:sqlite:./data/qa.db?journal_mode=WAL&busy_timeout=5000&foreign_keys=on'
$env:DB_DRIVER = 'org.sqlite.JDBC'
$env:DB_SCHEMA = 'classpath:schema.sql'
Push-Location $qa
try {
    java -jar $jar --server.address=127.0.0.1 --server.port=18973 --xunlian.ai-settings-directory=./data/ai-settings
} finally {
    Pop-Location
}
```

### 从第二个终端验证

等 `http://127.0.0.1:18973/api/health` 正常返回，再在根目录运行。浏览器用例默认调用已安装的 Edge，设置 `$env:BROWSER_CHANNEL = 'chrome'` 可选择 Chrome。默认关闭额外的真实 CF 同步，按需将 `SMOKE_CF` 改成 `1` 再跑第一个脚本。

```powershell
$env:SMOKE_BASE_URL = 'http://127.0.0.1:18973'
$env:SMOKE_CF = '0'
node scripts/smoke.mjs
node --experimental-strip-types scripts/smoke-practice.mjs
npm --prefix frontend run test:practice
```

### 组件、桌面和编辑器

```powershell
node --test code-review/test/workspace.test.mjs
node --test desktop/test/local-runner.test.js desktop/test/ide-diagnosis.test.mjs desktop/test/oj-submitter.test.js desktop/test/template-store.test.js ide-vscode/test/starter-editor.test.js frontend/test/debug-trace.test.mjs scripts/test/catalog.test.mjs
node scripts/ide-check/silent-submit.cjs
powershell -NoProfile -ExecutionPolicy Bypass -File .\scripts\Test-IdeDiagnosis.ps1 -FromSource
```

- 本机编译用例需要 g++ 和 Python。Electron 测试需要先启动过桌面版，也可以将 `electron.exe` 完整路径作为 `silent-submit.cjs` 的第一个参数。
- [静默交题测试](../scripts/ide-check/silent-submit.cjs) 使用真实 Electron 和临时配置，拦截页面请求，在内存生成 CF 和洛谷表单。正常用例必须只点击一次，异常用例必须零点击。验证码、账号不匹配、代码或编译器变化、题号变化和旧文件检查结果都应阻止自动点击。该测试不登录原站，不产生真实评测记录，不能证明线上页面仍与模拟结构相同。
- [插件联动测试](../scripts/Test-IdeDiagnosis.ps1) 使用独立的 VS Code 配置、Electron、临时 SQLite 和本机模型替身。用 `-ExtensionDir` 代替 `-FromSource` 可以指定已安装扩展目录。需要打包并安装时另行运行 `.\scripts\PackVsix.ps1 -Install`，然后重载编辑器窗口。
- 可选的后端集成测试需先准备本机 Docker，运行 `docker build -t xunlian-stress:1 scripts/stress-runner`。在构建终端设置 `$env:XUNLIAN_TEST_DOCKER = '1'` 启用容器用例，设置 `$env:XUNLIAN_LIVE_STATEMENT_TEST = '1'` 启用联网读取公开题面的用例，再执行 `Build.ps1`。详见 [对拍与压测](stress-workbench.md)。

## 接口索引

以下路径统一省略 `/api`。先登录取得 HttpOnly 会话 Cookie，再按账号读写。更新工作区时，对于带 `revision` 的请求请使用最新值。遇到 `409` 应先重新读取，核对变化后再操作。设置模型、后台任务、诊断决策等接口有各自的请求结构，具体字段以对应控制器为准。

### 训练工作区

| 功能 | 接口 | 用途 |
| --- | --- | --- |
| 探活与账号 | `GET /health`、`POST /auth/demo`、`POST /auth/register`、`POST /auth/login`、`POST /auth/logout` | 检查版本，进入演示或个人空间，退出会话 |
| 数据初始化 | `GET /bootstrap`、`GET /state`、`GET /problems` | 工作区与分页题库。当前计划和复盘可引用的题目随工作区返回 |
| 设置 | `PUT /profile`、`PUT /settings/ai`、`POST /settings/ai/test`、`DELETE /settings/ai` | 调整训练目标、时间预算、CF 账号和本机模型 |
| CF | `POST /sync`、`GET /sync`、`POST /sync/cancel`、`GET /cf/solved`、`GET /cf/upsolving` | 启动、查看、取消同步，查询已过和待补题 |
| 生成和选题 | `POST /plan/generate`、`POST /plan/tasks`、`DELETE /plan/tasks/{taskId}` | 生成本周计划，添加或移除任务 |
| 计划草稿 | `POST /plan/proposal`、`DELETE /plan/proposal/{proposalId}`、`POST /plan/accept` | 先生成待确认方案，再放弃或应用 |
| 版本 | `POST /plan/undo`、`POST /plan/restore` | 撤销上一次变更，或从指定历史版本恢复 |
| 共享方案 | `GET /templates`、`POST /templates`、`POST /templates/{id}/use`、`DELETE /templates/{id}` | 查看、发布、采用、作者删除 |
| 复盘 | `POST /feedback`、`POST /feedback/{feedbackId}/confirm` | 记录用时与完成情况，补充原站通过前是否用过帮助 |
| 画像 | `GET /profile/practice`、`PUT /profile/practice/note`、`GET /profile/model`、`GET /profile/utility` | 查询实战证据，订正卡点，查看专题掌握情况和训练效果 |
| 教练记忆 | `GET /memory`、`POST /memory`、`PATCH /memory/{id}`、`DELETE /memory/{id}`、`POST /memory/{claimId}/retest` | 读取、更正、停用或删除观察，预览与安排换题复测 |
| 今日回想 | `POST /memory/recall/answer`、`PATCH /memory/recall/settings`、`POST /memory/recall/examples`、`DELETE /memory/recall/examples/{id}` | 保存回答、修改偏好、增删反例 |
| 毛怪 | `GET /pet/state`、`POST /pet/feed`、`POST /pet/customize`、`POST /pet/hint` | 查看背包、投喂、自定义外观、请求提示 |

`POST /memory` 与 `PATCH /memory/{id}` 会返回整组观察与事件，前端直接用响应更新列表。按题复测、错因确认与独立完成确认分别保存，避免把一次错误推测当作已完成的题目。详见 [教练记忆与毛怪养成](教练记忆与毛怪养成.md)。

### 陪练、测评与代码

| 功能 | 接口 | 用途 |
| --- | --- | --- |
| 单题陪练 | `POST /practice`、`POST /practice/revisit`、`POST /practice/lab`、`GET /practice/{id}` | 开始、续练、重练或查看练习 |
| 练习过程 | `POST /practice/{id}/recall`、`POST /practice/{id}/hints`、`POST /practice/{id}/snippet`、`POST /practice/{id}/analysis` | 关联旧卡点，获取分层提示，分析所选片段，带题追问 |
| 结束练习 | `POST /practice/{id}/review-draft`、`POST /practice/{id}/finish` | 先生成草稿，确认后保存复盘 |
| 自动错因 | `GET /diagnosis/inbox`、`GET /diagnosis/{problemId}`、`GET /diagnosis/{problemId}/ide-target` | 记录列表、单题详情、编辑器关联信息 |
| 调试证据 | `POST /diagnosis/{problemId}/events`、`POST /diagnosis/{problemId}/analyze`、`POST /diagnosis/{problemId}/decision` | 写入摘要、调度分析、确认或撤回当前分析 |
| 概念快诊 | `GET /learning`、`POST /learning/generate`、`POST /learning/hint`、`POST /learning/assessment`、`POST /learning/challenge` | 出题、提示、诊断和预设程序验证 |
| 限时实战 | `GET /assessment`、`POST /assessment`、`POST /assessment/{id}/end`、`POST /assessment/{id}/settle`、`PUT /assessment/{id}/reflection`、`POST /assessment/{id}/cancel` | 查询、开赛、提前结束、结算、写复盘与取消 |
| 本机文件 | `POST /code/local`、`GET /code/local`、`GET /code/local/search`、`GET /code/local/file`、`POST /code/local/scan`、`GET /code/local/scan` | 指定本机目录、检索、查看文件、启动扫描、查询进度 |
| 目录报告 | `GET /code/workspace`、`POST /code/workspace`、`POST /code/workspace/chat`、`DELETE /code/workspace/{id}` | 读取或生成报告、追问和移除记录 |
| 分批扫描 | `POST /code/workspace/scans`、`POST /code/workspace/scans/{id}/batches`、`POST /code/workspace/scans/{id}/finish`、`DELETE /code/workspace/scans/{id}` | 建立扫描任务、分批处理、生成报告或取消任务 |
| 静态预检和审查 | `POST /code/precheck`、`POST /code/review`、`GET /code/review` | 预检只做静态检查。审查会保留结论，之后可查历史 |
| 单题反例 | `GET /counterexamples/probes/{task}`、`POST /counterexamples/probes/{task}/check`、`GET /counterexamples/history` | 获取检查点、核对输出、查看历史，详见 [反例检查](evidence-quickstart.md) |
| 反例复查 | `POST /counterexamples/probes/{task}/open`、`POST /counterexamples/probes/{task}/repair`、`POST /counterexamples/probes/{task}/confirm` | 打开检查，重新核对修正后的输出，确认记录 |
| 对拍任务 | `GET /practice/{task}/stress/statement`、`GET /practice/{task}/stress/readiness`、`POST /practice/{task}/stress/generate`、`POST /practice/{task}/stress/jobs` | 读取题面、检查环境、生成程序和运行任务 |
| 对拍结果 | `GET /practice/{task}/stress/jobs/latest`、`GET /practice/{task}/stress/jobs/{id}`、`POST /practice/{task}/stress/jobs/{id}/cancel` | 查询和取消任务 |

### 编辑器到原站的交题路径

1. **VS Code → Electron。** 扩展通过 `xunlian.bridgeUrl` 连接默认的 `http://127.0.0.1:10043`。这里直接使用 `GET /ide/health`、`POST /ide/open`、`POST /ide/active`、`POST /ide/save-ack` 和 `POST /ide/templates/render-starter`，路径没有 `/api` 前缀。
2. **Electron → 本机 Java 服务。** `GET /api/ide/runtime` 检查协议，`GET /api/ide/tasks` 读取计划，`GET /api/ide/problems/{key}/statement` 获取题面。点击提交时，客户端核对题目、保存结果、本机评测编号和代码摘要，随后检查原站表单。
3. **判题 → 训练记录。** CF 用 `GET /api/ide/cf/recent` 查询公开提交，参数包括 `handle`、`contestId`、`index`、`afterEpoch` 和 `submissionId`。洛谷读取对应评测详情。`POST /api/ide/submit-record` 用于写本机记录，调用它不会向原站发送源码。已有练习和复盘会保留。符合条件的原站通过会记录为 `unverified`，仍需本人确认是否独立完成。

## 数据库与迁移

### 默认 SQLite

[应用配置](../backend/src/main/resources/application.properties) 允许用环境变量覆盖连接参数。启动时由 [CoachApplication](../backend/src/main/java/cn/xunlian/CoachApplication.java) 为通常的 SQLite 文件路径创建父目录，再执行 [建表脚本](../backend/src/main/resources/schema.sql)。

```properties
spring.datasource.url=${DB_URL:jdbc:sqlite:./data/xunlian.db?journal_mode=WAL&busy_timeout=5000&foreign_keys=on}
spring.datasource.driver-class-name=${DB_DRIVER:org.sqlite.JDBC}
spring.datasource.hikari.maximum-pool-size=${DB_POOL:4}
spring.sql.init.schema-locations=${DB_SCHEMA:classpath:schema.sql}
```

WAL 支持读写并行，写冲突最多等待 5 秒，外键检查按连接开启。SQLite 同时只允许一个写事务，默认连接池上限为 4。`workspaces.revision` 负责检测多窗口同时修改工作区的情况。

| 数据 | 表 |
| --- | --- |
| 账号、会话与工作区 | `accounts`、`auth_tokens`、`workspaces` |
| 题库、提交与共享计划 | `problems`、`cf_submissions`、`plan_templates` |
| 观察、事件、结论与依据 | `observations`、`training_events`、`coach_claims`、`coach_evidence`、`memory_imports` |
| 回想、反例与个人偏好 | `recall_attempts`、`recall_examples`、`recall_preferences` |
| 练习、帮助记录与迁移验证 | `practice_signals`、`coaching_help`、`transfer_study`、`diagnostic_sheets` |
| 代码审查与工作区 | `code_reviews`、`code_workspaces` |
| 桌宠背包和奖励流水 | `pet_accounts`、`pet_receipts` |

演示空间和个人账号共用数据库文件。迁移前先关闭相关服务，再备份完整的 `data/` 目录，包含可能存在的 `-wal` 和 `-shm` 文件、个人模型配置、桌面数据。外部解法目录需要单独备份。不要将这些文件加入 Git。

### 可选 MySQL

先建好 UTF-8 数据库。新终端中设置连接、驱动和对应的 [MySQL 建表脚本](../backend/src/main/resources/schema-mysql.sql)。以下示例交互读取凭据，避免把密码写到脚本中。

```powershell
$credential = Get-Credential -Message '请输入 MySQL 账号和密码'
$env:DB_URL = 'jdbc:mysql://127.0.0.1:3306/xunlian?useUnicode=true&characterEncoding=utf8&serverTimezone=Asia/Shanghai'
$env:DB_DRIVER = 'com.mysql.cj.jdbc.Driver'
$env:DB_SCHEMA = 'classpath:schema-mysql.sql'
$env:DB_USER = $credential.UserName
$env:DB_PASSWORD = $credential.GetNetworkCredential().Password
try {
    powershell -NoProfile -ExecutionPolicy Bypass -File .\scripts\Start.ps1
} finally {
    $env:DB_PASSWORD = $null
}
```

切换配置只会连接到指定数据库。SQLite 里的账号和历史不会自动复制过去，需要单独迁移。默认测试使用 SQLite，部署 MySQL 时请在目标版本上复验。

## 更新题库

[专题数据](../scripts/topics.mjs) 维护专题、标签映射、洛谷精选练习和补充几何题。[导入脚本](../scripts/seed-catalog.mjs) 接受 CF 官方 `problemset.problems` 接口返回的完整 JSON 文件。以下两种刷新方式任选一种，会重写仓库内的三份快照。

```powershell
# 在线读取 CF 公开题库
node scripts/seed-catalog.mjs

# 或者使用已经下载的 JSON 文件
node scripts/seed-catalog.mjs 'D:\snapshots\problemset.problems.json'
```

检查 `backend/src/main/resources/` 下 `catalog.json`、`topics.json` 和 `catalog-info.json` 的差异，再运行 `node --test scripts/test/catalog.test.mjs` 和构建脚本。离线回归会在临时目录里重建题库，核对题号、洛谷元数据、专题示例和统计。洛谷 P1452、P1742 保留原有专项练习信息，不虚构 CF 评分。CF 个人同步与公共题库刷新是两个操作。

### 外部资料与历史

- [CF API 方法与字段](https://codeforces.com/apiHelp/methods?locale=en)
- [CF API 请求频率与公开数据说明](https://codeforces.com/apiHelp/?locale=en)
- [洛谷开放平台官方介绍](https://help.luogu.com.cn/about-us)

仓库早期整合了五份实现。`main` 提供基础账号和训练流程，`sqlitwork` 引入 SQLite 和教练记录，`CLY` 补充画像、限时实战与本地模型。`feat-gan-chenhua-acm-training` 贡献专题、题库、诊断与 CF 同步，`feat-local-code-memory` 提供独立代码记忆工具。早期合并细节见 [历史验收记录](验收记录.md)。其中统计对应当时的版本，当前功能以 [README](../README.md) 和本次构建结果为准。

# ACM-Agent- · 循练编程与算法成长平台

面向软件开发项目课的 ACM 训练教练。可以从已有的 Codeforces 提交、单题练习或本地代码开始，记录调试卡点，再通过新题验证改进。

进入「画像 → 实战复盘」查看[自动错因分析](docs/自动错因分析.md)。从单题陪练写代码、同步判题或在关联的本地对拍台复测，配置模型后，教练自动根据公开题号、标签和调试摘要分析错因。点「确认并记住」即可加入长期记忆，也可以忽略。专题统计和限时训练在同页的其他标签中。详见 [实战画像与演示步骤](docs/实战画像.md)。

「教练 → 长期记忆」顶部是「今日回想」，可以回顾错因或盲写反例。「画像 → 概念快诊」提供两条选择题路线、按需 AI 出题和三组代码验证挑战。详见 [学习记忆使用与验收](docs/学习记忆.md)。

新版入口见 [教练记忆与毛怪养成](docs/教练记忆与毛怪养成.md)。桌面端在系统托盘退出旧版后，双击「启动桌面客户端.bat」。网页版和桌面端可任选其一，请避免新旧服务同时写入同一训练库。

## 快速启动

在 Windows 双击根目录的 `启动.bat`，然后访问 [训练工作台](http://127.0.0.1:18080)。首次进入课程演示空间，可以从左下角创建独立账号。

登录或注册时可选择「在此设备保持登录 30 天」，默认关闭。个人设置里填写 CF Handle 后点「绑定并同步」，无需预先保存整张表单。同步成功后到「教练 → 对话与计划」试试「本周只练二分和搜索，每天训练 90 分钟，周日休息」。

首次构建需要联网。推荐 Node.js 22.12+、npm 和 JDK 17+。启动脚本优先使用电脑上已有的工具和用户缓存，缺少时会把所需的 Node.js、JDK 或 Maven 下载到用户目录下的 `~/.cache/acm-coach-tools`。本机也可用 `JAVA_HOME` 指定 JDK。首次构建会安装前端依赖、构建页面，并运行后端回归测试。`frontend/node_modules` 存在且 `package-lock.json` 未变时会跳过依赖安装。

```powershell
# 构建并运行测试
powershell -NoProfile -ExecutionPolicy Bypass -File .\scripts\Build.ps1

# 启动已构建的版本，默认仅监听本机
powershell -NoProfile -ExecutionPolicy Bypass -File .\scripts\Start.ps1
```

修改源代码后重新执行构建。运行窗口中按 Ctrl+C 停止。数据保存在项目根目录的 `data/xunlian.db`，这是 SQLite 单文件库，同目录下还会出现 `xunlian.db-wal` 与 `xunlian.db-shm` 两个伴随文件。请保留整个 `data/` 目录以继续使用已有账号和计划；删掉它并重新启动会回到初始演示数据。

默认端口为 18080。如该端口已被占用，设置 `$env:XUNLIAN_PORT = '18081'` 后重新执行 `Start.ps1`；脚本会在启动前检查端口并给出占用提示。仅本机访问，需要局域网演示时设置 `$env:SERVER_ADDRESS = '0.0.0.0'`。

## 已实现的流程

1. 默认演示空间包含虚构的学员、训练安排和两条复盘，页面明确标记演示来源。
2. 注册账号或登录后，拥有独立的训练目标、CF handle、时间预算、计划和复盘。密码使用 BCrypt，登录状态使用 HttpOnly 会话 Cookie。
3. 在个人设置保存 CF handle，点击同步。后端通过 CF 官方 API 读取公开信息和提交记录，按两秒以上的间隔请求。
4. 首次同步自动分页读取完整公开提交历史。后续快速同步刷新最新一页及新增记录，完整重同步用于刷新较早的重判结果。支持进度查看与取消，失败或取消保留上次成功结果。
5. 生成本周计划，按专题、难度范围和本周剩余日期排期，排除已知通过题与已记录完成题。已有反馈任务保留；候选按专题与难度排序后，每次生成按版本号在靠前的候选池内换一批题，因此同样的设置连续生成会得到不同安排。
6. 跳转 CF 或洛谷原题练习，在任务中记录独立完成、参考题解或仍然卡住，以及实际用时和文字复盘。
7. 每次替换计划都会把旧版本存入历史（最多保留 15 版），周计划页可查看各版本时间、题量与依据，并恢复到任意一版；恢复本身也可撤销，新增复盘始终保留。
8. 题库支持搜索、分组专题、CF 难度及完成状态筛选，后端分页；专题练习与 CF 已通过列表均可跳转原题。计划可导出 JSON，方便课堂检查。
9. 中文自然语言直接说时间：`这周六抽半小时，周四没时间` 会解析成具体槽位，界面回显“周六 30 分钟；周四休息”。复盘文字会自动抽取错因（边界、复杂度、审题、实现、算法、时间），写入能力画像与教练记忆。
10. 能力画像按专题给出 1～5 级、样本数、独立完成率、用时偏差和逐条证据；难度分布按 200 分一档统计。
11. 教练记忆存在 SQLite 的 `observations` 表中，每条都带来源（复盘 / 审查 / 设置 / 手动）。用户可以更正、停用或删除；生成调整方案时会引用这些依据，并在方案里列出“依据”清单。
12. 代码审查支持在本机选 C++ 文件、预览行号、勾选要提交的片段。后端先跑规则检查（整数中点溢出、memset 误用、`%d` 读 long long、浮点相等、循环内 endl、数组上界、复杂度层数等），配置模型后再叠加语义审查。源码不入库，只保存文件名、行数与结论。
13. 新增专题与路线页面，提供前置知识、学习检查点及对应练习，可将路线或细分专题加入训练方向。
14. 两条诊断路线各有 26 组本地题。也可主动用 AI 补弱或拓展专题，模型题需经打乱选项复核。提交后可查看逐级提示记录、设置训练专题，并跳转到讲解与实战题。
15. 新增二分边界、整数溢出和整数除法三组预设代码验证挑战，支持提交反例、比较预设程序与参考结果，并保存解释。
16. 新增训练方案库：用得顺手的周计划可以连同名称、使用说明、专题和难度保存为共享方案；其他学员可以按名称/说明搜索、按专题筛选，直接采用为本周计划。采用时任务重新编号、状态重置，原计划进入历史可撤销；只有作者本人能删除自己保存的方案。演示空间可以浏览；点击保存或采用会先进入登录界面，登录个人账号后自动继续。

个人设置可记录目标比赛日期与自报荣誉或参赛经历。训练计划页展示目标日期。自报经历作为背景，能力等级继续依据训练证据。

## 单题陪练

「接着这条追问」使用当前练习中关联的最多四条分析结果回答，保存答复和关联，不保存原始追问或代码到数据库。WA 会区分题面公开样例和 AI 拟的小用例；推导的输出需手算核对。TLE 只在能引用题面约束且定位到当前片段时展示数值估算；其他情况给检查步骤，不假装运行过程序。

「AI 生成复盘草稿」根据当前练习的陪练分析结果和已同步判题状态，先给出待核对的问题和下一次检查建议。生成不会保存复盘、结束练习或覆盖文字；可以只填入空白字段，再编辑确认。未配置 AI 时使用本地规则。没有同步提交时不会推断是否通过，也不会读取提交源码。

登录个人账号后，从计划或题库进入单题练习。刷新页面后可以从同一链接或计划继续。原站提交在同步后按账号、题号和时间匹配。编辑器中的相邻版本、已关联的 IDE 自测和对拍结果会提供结构化调试摘要。只有判题结果时不猜测具体代码。确认错因与归档分开。归档用时默认取计时数据，外部帮助可自行核对。未见 AC 且结果未知时可以返回画像保留练习。

「只要一条提示」提供分层提示。「让 AI 解释题面」会按当前 Codeforces 题号读取公开题面、输入输出说明和样例，优先原站，失败后尝试洛谷公开镜像；读不到就说明，不凭题名猜。此按钮仅向已配置的模型发送题目信息，不发送表单中的描述和代码。配置模型后，「发送给 AI 分析卡点」用于主动求助，会向模型发送本次描述、所贴代码和已取得的题面。取消该选项可只做本地检查。自动错因分析另走摘要通道。数据库只保留本次练习最近 10 条讲解与分析结果，不保存原始请求、源码字段或下载的题面。卡点和未提交的复盘草稿保存在当前账号的本机浏览器，完成复盘后清除；源码草稿默认不保存，可单独选择保存在本机。旧版诊断题不再作为陪练必经步骤。

## AI 配置

默认规则教练可直接使用，界面会显示“规则生成”。规则模式依据保存的复盘确定巩固专题，并支持“周六30分钟”“周四没时间”“每天30分钟”等时间条件。

在本机打开循练并登录个人账号，进入「个人与模型设置 → 大模型教练配置」，可一键填入 DeepSeek 官方地址和模型，或填写其他 Chat Completions 兼容服务。填好 API Key 后点「保存设置」或「保存配置」。模型自动分析有效的调试线索，调用可能产生费用。可用「测试连接」核对服务是否可用。远程服务地址使用 HTTPS，本机模型服务可使用 HTTP。

个人配置按账号加密保存在本地 `data/ai-settings/`，与业务数据库分开。接口只返回地址、模型及是否已保存 Key。请保护整个目录的文件访问权限，能够读取其中所有文件的本机进程也能解密配置。页面支持替换或清除配置；更换服务地址时须重新填写 Key。

也可以在启动服务的终端设置下列环境变量，作为没有个人配置时的默认服务。

```powershell
$env:AI_BASE_URL = 'https://your-provider.example/v1'
$env:AI_API_KEY = 'your-key'
$env:AI_MODEL = 'your-model'
powershell -NoProfile -ExecutionPolicy Bypass -File .\scripts\Start.ps1
```

模型会收到训练目标、能力画像摘要、教练记忆中的有效观察、近期复盘、时间预算和候选题。后端逐项检查候选 ID、重复题、日期、最少用时和日预算，并校验模型给出的“依据”是否真的出自记忆或画像，编造的引用会被丢弃。超时、接口错误、格式错误或校验失败时展示规则方案及回退状态。代码审查走同一条通道，只发送用户勾选的片段。

## 数据与技术结构

- 前端使用 Vue 3、TypeScript、Vite 与 Lucide 图标。页面覆盖概览、诊断验证、专题路线、题库、CF 已做题、周计划、能力评估、复盘、教练工作台与设置。
- 训练起点支持 1～3500，默认跟随已同步的 CF Rating；结合原平台评分与人工精选练习安排任务，不同平台的难度分别保留。
- 后端使用 Spring Boot 3.5.7、Java 17 API、JdbcTemplate。默认使用 SQLite 单文件库（`data/xunlian.db`），另附 MySQL 结构，可用 `DB_DRIVER`、`DB_SCHEMA` 切换。
- `accounts` 保存账号，`problems` 保存题目，`cf_submissions` 保存提交记录。`workspaces` 将偏好、计划、反馈与版本作为 JSON 聚合保存，使用 revision 乐观锁防止并发覆盖。
- `observations` 保存教练记忆（目标、易错点、代码问题、优势、约束），`training_events` 保存计划生成、复盘、调整、审查等事件，`code_reviews` 保存审查结论。
- 计划、反馈、诊断与挑战结果采用聚合存储，新增字段兼容已有工作区数据；题目查询使用内存目录与后端分页，工作区接口仅返回当前计划及复盘引用的题目。
- 排期用时按同专题历史「实际用时 / 估计用时」的中位数校准，样本不足时回退到题库估计值。
- 中文处理是自实现的轻量方案：中文数字归一、星期与相对日期槽位、否定与程度修饰，配合正则与词典，不引入分词库。`backend/src/test/java/cn/xunlian/NlpTest.java` 是这部分语料的回归测试。
- 题库包含 2026-11-12 的 11511 道 CF 官方公开题目元数据和 71 道洛谷精选题，共 11582 道；84 个专题覆盖基础、搜索、动态规划、数据结构、图论、树算法、数学、计算几何、字符串与进阶。洛谷名称为人工整理的训练主题，难度与详情以原题为准。
- CF 难度与洛谷难度分别保存。训练用时是排期估计，实际用时来自反馈。CF AC 状态单独展示，独立完成情况由本人反馈。
- 同步可补充快照外的题目，因此本机目录总数可能高于内置快照数量。旧版已通过记录缺少题目元数据时，已做题列表仍显示题号、通过日期和原题入口；完整同步后补齐详情。
- handle 关联用于查询公开记录，尚未验证账号所有权。演示空间为本机共享示例，独立账号拥有独立工作区。

前端开发时分别启动后端和前端。

```powershell
# 终端一，在 backend 中运行，确保 JAVA_HOME 指向 JDK 17+
mvn spring-boot:run

# 终端二，在 frontend 中运行，Vite 将 /api 代理到 18080
npm ci
npm run dev
```

应用启动后，可以执行接口冒烟检查。每次检查创建独立的验收账号。

```powershell
node scripts/smoke.mjs

# 加上真实 CF 同步及重复同步去重检查
$env:SMOKE_CF = '1'
node scripts/smoke.mjs
```

单题陪练的浏览器测试使用独立测试账号和本机模拟模型。先在单独的工作目录启动新构建的 JAR，再将 `SMOKE_BASE_URL` 指向该实例。测试默认使用已安装的 Edge，设置 `BROWSER_CHANNEL=chrome` 可以使用 Chrome。

```powershell
$env:SMOKE_BASE_URL = 'http://127.0.0.1:18973'
npm --prefix frontend run test:practice
```

当前验收证据见 `docs/验收记录.md`。该记录区分已执行检查和后续需要验证的内容。

## 接口一览

全部接口在 `/api` 下，返回 JSON。会改数据的接口都要求带上当前的 `revision`，不一致时返回 409 并提示刷新，避免两个标签页互相覆盖。

| 分组 | 接口 | 说明 |
| --- | --- | --- |
| 会话 | `GET /health` | 返回版本号，用于启动探活 |
| | `POST /auth/demo`、`/auth/register`、`/auth/login` | 登录后下发 HttpOnly 会话 Cookie |
| | `GET /bootstrap`、`GET /state` | 一次取回工作区、题库、已通过题与同步状态 |
| 设置与同步 | `PUT /profile` | 保存目标、handle、每日时间预算 |
| | `POST /sync`、`GET /sync` | 启动 CF 同步任务、查询任务进度 |
| 计划 | `POST /plan/generate` | 按专题与剩余日期生成本周计划 |
| | `POST /plan/proposal` | 保存待确认草稿，保留原计划 |
| | `POST /plan/accept`、`POST /plan/undo` | 应用方案、撤销上一次计划修改 |
| | `POST /plan/restore` | 按版本号恢复到任意历史计划（需带 revision） |
| 方案库 | `GET /templates` | 浏览共享方案，标注是否由当前账号保存 |
| | `POST /templates` | 把当前周计划保存为共享方案（需个人账号） |
| | `DELETE /templates/{id}` | 作者删除自己保存的方案 |
| | `POST /templates/{id}/use` | 采用共享方案为本周计划，需带 revision |
| 实战画像 | `GET /profile/practice` | 查看本机已有判题和代码报告，可按 CF 题号查早期记录 |
| 自动错因 | `GET /diagnosis/inbox`、`GET /diagnosis/{problemId}` | 获取可回看记录及单题分析 |
| 调试记录 | `POST /diagnosis/{problemId}/events` | 接收改动类型与运行结果摘要 |
| 自动分析与记忆 | `POST /diagnosis/{problemId}/analyze`、`POST /diagnosis/{problemId}/decision` | 自动调度或读取当前分析，按当前版本确认、忽略、恢复或撤销 |
| 卡点与样例 | `PUT /profile/practice/note` | 按题记录、订正或移除个人卡点与一组调试样例 |
| 续练或重练 | `POST /practice/revisit` | 复用进行中的练习，或从已完成的题创建新一次练习 |
| 复盘与画像 | `POST /feedback` | 记录完成情况、用时与文字复盘，同时抽取错因 |
| | `GET /profile/model` | 按专题返回等级、样本、独立完成率、证据与难度分布 |
| | `POST /feedback/{id}/confirm` | 补充确认原站通过前是否使用帮助 |
| 教练记忆 | `GET /memory`、`POST /memory` | 读取观察与事件、手动补充一条观察 |
| | `PATCH /memory/{id}`、`DELETE /memory/{id}` | 更正或停用、删除某条观察 |
| | `POST /memory/{id}/retest` | 预览或确认换题复测 |
| 桌宠 | `GET /pet/state`、`POST /pet/feed`、`POST /pet/customize` | 查看背包、投喂、选择已解锁气球 |
| IDE 本地预检 | `POST /code/precheck` | 静态检查，不调用模型或写审查记忆 |
| 代码审查 | `POST /code/review` | 提交选中片段，返回问题清单与审查记录 |
| | `GET /code/review` | 读取历史审查记录 |

`POST /memory` 与 `PATCH /memory/{id}` 返回的是整表观察加事件列表，前端拿到后直接覆盖，不需要本地拼装。这一点在 `scripts/smoke.mjs` 与 `CoachFlowTest` 里都有断言守着——早先返回单条时，界面做过一次操作就会把列表清空。

## 数据库

### 默认：SQLite 单文件库

不需要安装数据库服务，也不需要账号密码。首次启动自动建表并写入演示数据，之后的读写都在 `data/xunlian.db` 一个文件里完成。数据层只用 `JdbcTemplate` 与手写 SQL，没有引入 JPA 或 ORM。

连接参数在 `backend/src/main/resources/application.properties`，每一项都可以用环境变量覆盖：

```properties
spring.datasource.url=${DB_URL:jdbc:sqlite:./data/xunlian.db?journal_mode=WAL&busy_timeout=5000&foreign_keys=on}
spring.datasource.driver-class-name=${DB_DRIVER:org.sqlite.JDBC}
spring.datasource.hikari.maximum-pool-size=${DB_POOL:4}
spring.sql.init.schema-locations=${DB_SCHEMA:classpath:schema.sql}
```

连接串上三个参数各有用途，缺一项就会在特定场景出问题：

- `journal_mode=WAL`：写事务不再阻塞读。页面一边刷新列表一边点同步时，读请求不会卡住。
- `busy_timeout=5000`：写冲突时最多等待 5 秒再放弃。默认行为是立刻抛 `SQLITE_BUSY`，在“点得快一点”就会撞上。
- `foreign_keys=on`：SQLite 的外键约束默认是关闭的，必须每个连接显式打开。

`DB_POOL` 默认 4 而不是常见的 10：SQLite 同一时刻只允许一个写事务，连接开太多只会把冲突从数据库内部推成线程排队，反而更难排查。

SQLite 不会自动创建目录，所以在全新检出（`data/` 不存在）时直接连库会失败，报 `path to './data/xunlian.db' ... does not exist`。`CoachApplication.main` 在启动 Spring 之前先按 `DB_URL` 解析出文件路径、剥掉 `?` 后面的查询参数、跳过 `:memory:` 与 `file:` 形式，再用 `Files.createDirectories` 把父目录建好。`data/` 已被 `.gitignore` 排除，不会误提交个人数据。

表结构在 `backend/src/main/resources/schema.sql`，全部是 `CREATE TABLE IF NOT EXISTS`，可重复执行。八张表：

| 表 | 内容 |
| --- | --- |
| `accounts` | 账号、BCrypt 密码摘要、是否演示账号 |
| `workspaces` | 训练目标、计划、复盘、方案聚合为 JSON 保存，靠 `revision` 列做乐观锁 |
| `problems` | 题库元数据，CF 与洛谷字段分开存 |
| `cf_submissions` | CF 提交记录，按提交 ID 去重 |
| `observations` | 教练记忆，带出处（`source_type`/`source_id`）与权重 |
| `training_events` | 训练事件时间线 |
| `code_reviews` | 审查结论，只存文件名、行数与字符数，不存源码 |
| `plan_templates` | 共享训练方案：作者、名称、说明、专题、难度与方案 JSON，带采用次数 |

训练观察按账号、专题和错因关联复盘，重复保存同一份复盘会替换原证据。不同题数和练习次数分别统计。养成背包按账号独立保存。更多表结构与复测规则见 [教练记忆与毛怪养成](docs/教练记忆与毛怪养成.md)。

演示账号和个人账号保存在同一个数据库里。请先退出所有正在使用此目录的服务并完整备份数据，试用时建议使用单独的数据目录。

WAL 模式下最近的写入先落在 `xunlian.db-wal`，主库文件会长时间停留在很小的体积（刚启动时可能只有 4 KB，而 `-wal` 有 1 MB 以上）。所以要备份或换机器，请把三个文件一起拷，或者先停掉服务让 SQLite 做一次 checkpoint，只拷 `xunlian.db` 会丢掉最近的改动。

### 切换到 MySQL

先创建 UTF-8 数据库，再设置连接信息。首次启动自动建表，表结构在 `schema-mysql.sql`，与 SQLite 版字段一致，只是类型和 upsert 写法不同。

```powershell
$env:DB_URL = 'jdbc:mysql://127.0.0.1:3306/xunlian?useUnicode=true&characterEncoding=utf8&serverTimezone=Asia/Shanghai'
$env:DB_DRIVER = 'com.mysql.cj.jdbc.Driver'
$env:DB_SCHEMA = 'classpath:schema-mysql.sql'
$env:DB_USER = 'your-db-user'
$env:DB_PASSWORD = 'your-db-password'
powershell -NoProfile -ExecutionPolicy Bypass -File .\scripts\Start.ps1
```

`DB_SCHEMA` 必须跟着一起切，否则会把 SQLite 方言的 DDL（`INTEGER PRIMARY KEY AUTOINCREMENT` 等）发到 MySQL。两个驱动都在 `pom.xml` 里，不需要改代码。切换数据库后会使用新库中的记录，原 SQLite 数据需要另行迁移。


## 对接资料

- [CF API 方法与字段](https://codeforces.com/apiHelp/methods?locale=en)
- [CF API 请求频率与公开数据说明](https://codeforces.com/apiHelp/?locale=en)
- [洛谷开放平台官方介绍](https://help.luogu.com.cn/about-us)

洛谷采用原题跳转和手动反馈。教练端、集训队管理和学习效果长期评价可以纳入后续迭代。当前学习路线用于设置训练方向，知识点建议和诊断结果以理解题记录呈现。预设代码验证依据固定程序执行结果，文字解释作为个人复盘保存。真实模型仍需配置服务后联调，完整工具调用 Agent、内容管理后台和自由代码评测属于方案中的后续工作。

## 更新题库

运行 `node scripts/seed-catalog.mjs` 可从 CF 官方 API 刷新快照。也可以传入已下载的官方 JSON 文件路径。`scripts/topics.mjs` 是专题和洛谷精选练习的统一数据源。刷新后重新构建，已有个人记录会保留。

## 版本来源与合并说明

本仓库由 `soft/` 下的五个分支快照合并而成，合并过程保留了每个分支的独立提交历史（`git log --graph` 可查）：

| 来源目录 | 主要内容 | 合并去向 |
| --- | --- | --- |
| `ACM-Agent--main` | 首版骨架：账号、计划、反馈、调整、撤销 | 作为合并基线 |
| `ACM-Agent--sqlitwork` | SQLite 存储、教练记忆、能力画像、代码审查规则引擎 | 已包含在 CLY 中，作为基线分支保留 |
| `ACM-Agent--CLY` | 能力评估、限时短测、代码工作区、本地模型配置 | 合并主干 |
| `ACM-Agent--feat-gan-chenhua-acm-training` | 题库快照（11580 题）、84 个专题、诊断理解题、代码验证挑战、CF 完整/增量同步 | 并入主干：题库按 `id` 取并集（新增 2 道洛谷精选题），接口、导航、设置页逐一合并 |
| `ACM-Agent--feat-local-code-memory` | 独立 `code-review/` 本地代码记忆应用 | 整体并入，路径与 Node 版本要求已调整 |

合并中人工处理的冲突集中在：`CoachController`（接口取并集）、`Models`（工作区字段取并集）、`Planner`（候选过滤改为动态专题 + 等级区间）、`CodeforcesClient`（采用完整/增量同步并补写覆盖时间字段）、`App.vue`（导航与页面取并集，专题选择改为 `TopicPicker`）、`catalog.json`（按 id 合并 11582 题）。测试侧把 `CodeforcesSyncTest` 从 H2 切到与生产一致的 SQLite 临时库。

验证结果：前端 `vue-tsc` 与 `vite build` 通过；后端 `mvn verify` 通过（28 项测试，0 失败）；打包后的 JAR 实际启动后，`/api/bootstrap`、`/api/problems`、`/api/learning`、`/api/memory`、`/api/profile/model`、`/api/plan/generate` 均返回 200，题库 11582 道、84 个专题；`code-review` 的 9 项测试全部通过。详见 `docs/验收记录.md` 的「合并版本复验」一节。

## 单题反例检查

在个人账号下进入「周训练计划 → 试用反例检查（CF706B）」，或者打开计划里的 CF706B 单题陪练，使用「检查程序输出」。系统核对你在自己的环境里运行程序后贴回的输出，不执行源码，也不让模型猜正确答案。详见 [快速上手](docs/evidence-quickstart.md)。

同一个单题陪练页也可打开 [自动对拍与压测](docs/stress-workbench.md)：导入或生成 C++ 程序、审查后隔离运行，查看首个反例和本地资源测量。

## 桌面客户端和自动对拍

双击「启动桌面客户端.bat」启动桌面窗口和毛怪，默认使用本机 18082。见 [合并版启动说明](docs/desktop-integration.md)。使用 `scripts/Test-IdeDiagnosis.ps1` 可验证真实 VS Code 插件与桌面端的联动，详见[验收步骤](docs/自动错因分析.md#可重复的-vs-code-联动测试)。

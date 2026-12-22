# ClaimCheck · 文档声明与代码事实一致性核验系统

> AI 写代码顺手写文档，文档里的「支持三角色」「45 个接口」「607 个 jar」「双击 reset-db.bat 就能跑」有多少是真的？
> ClaimCheck 把文档里**可验证的声明**抽出来，逐条拿仓库和数据库对质，给出 **证实 / 证伪 / 存疑** 三态结论和可定位的证据。

技术栈：**Vue 3 + Element Plus + ECharts** ／ **Jakarta Servlet 6（纯 Servlet）+ JDBC + Gson + MySQL 8/9 + Maven**。

![系统架构](assets/architecture.svg)

## 一、它解决什么

工程文档（README、AGENTS.md、论文稿）里的声明是自然语言，没人逐条核对。ClaimCheck 处理 8 类能被机器验证的声明，外加两项专项检查（目录树 TREE、文档内矛盾 CONFLICT）：

<!-- claimcheck:ignore-start 本表是规则说明，示例文字不是对本仓库的声明 -->
| 规则 | 文档里长什么样 | 数据源 |
|---|---|---|
| FILE | `reset-db.bat`、`src/api/request.ts` | 仓库文件清单（跳过 node_modules / target / dist 等） |
| JAR_COUNT | 「N 个 jar」 | `**/lib/**.jar` 的数量与总大小 |
| TABLE_COUNT | 「N 张数据表」 | 全部 `.sql` 的 `CREATE TABLE`，按表名去重 |
| ENDPOINT_COUNT | 「N 个接口」 | 只认 OpenAPI / Swagger 规格；没有规格一律存疑 |
| DATA_COUNT | 「N 只猫 / N 条事件 / N 名志愿者 / N 个账号」 | 仓库 `.sql` 里 `INSERT INTO` 的元组数；在线库 `COUNT(*)` 只作参考 |
| NPM_SCRIPT | `npm run dev` | `package.json` 的 `scripts` |
| ROLE | `ADMIN`、`ZONE_ADMIN`、`VOLUNTEER` | 源码里的独立词（大小写敏感） |
| TECH | `Vue 3`、`Element Plus`、`MySQL`、`Gson` | `package.json` / `pom.xml` / requirements / Dockerfile（带主版本时比主版本） |
| TREE | 目录树代码块里的 `├──` / `└──` 条目 | 按缩进还原完整相对路径，比对文件系统（文件/目录是否存在） |
| CONFLICT | 同一 `claim_key` 在文档里出现两个不一致的声称值 | 不需要仓库：判存疑（无法判断哪处为准，交人工裁决） |
<!-- claimcheck:ignore-end -->

每个规则配一个**确定性探针**，每条结论都带证据（仓库内相对路径、行号、实际值）；**拿不到证据就写存疑，不猜、不编**。

数量类的写法也能读：「约 20 个」「近 30 张」「超过 40 条」「5~6 张」「六张表」都能抽出来，按区间判定；`JAR_COUNT` 带上体积时（「607 个 jar / 23MB」）连体积一起比（容差 10%）；`TECH` 带主版本时（Vue 3、Servlet 6）会拿依赖的实际主版本比，不等就证伪。

一次实测（一份 2 万字的真实项目 README）：**78 条声明，证实 61 / 证伪 14 / 存疑 3，用时约 1.5 秒**。证伪里包括数量对不上（文档写「`lib/` 有 607 个 jar」，实际数到 68 个）、文件对不上（目录树列的 6 个 `.bat` 脚本仓库里一个都没有）、目录树里列的 `frontend/src/store/` 不存在；存疑的是「45 个接口」（没有 OpenAPI 规格、也没有可数的路由注解）与 2 条文档内矛盾（同文档两处对同一件事写法不同）。

## 二、功能

| 能力 | 说明 | 前端入口 |
|---|---|---|
| 项目登记 | 本地仓库路径（「选择文件夹…」由本机后端进程内直接调 Windows Shell 的 IFileOpenDialog 弹系统文件夹选择框，不依赖 powershell 子进程；弹不出时自动退回网页内目录浏览）+ 文档相对路径 + 可选数据库连接（用于核对记录数） | `#/projects` 新建/编辑弹窗 |
| 一次核验 | 抽声明 → 逐条探针 → 写库 → 汇总三态计数 | 点「运行核验」 |
| 报告页 | 三态统计卡片 + 环形图；按 已证实/证伪/存疑 过滤；每条声明一张卡片（原文、期望、实查、证据、行号） | `#/runs/:id` |
| 人工裁决 | `改文档` / `补代码` / `接受现状` / `确认为真` + 备注，追加留痕 | 每条声明的「裁决」按钮 |
| 基线对比 | 把一次记录设为基线 → 再核验 → 列出「新增 / 消失 / 结论变化」的声明（修复清单） | 报告页顶部 |
| 全局统计 | 项目数、核验次数、声明总数、三态累计 | 项目页顶部数字条 |

规则表、判定口径、claim_key 与已知边界见 [`docs/rules.md`](docs/rules.md)；架构与表设计见 [`docs/architecture.md`](docs/architecture.md)；
两分钟演示脚本见 [`docs/demo-script.md`](docs/demo-script.md)；简化版论文见 [`paper/paper.md`](paper/paper.md)。

## 三、目录结构

```
claimcheck/
├── backend/                       Maven war 工程（纯 Servlet，6 个 Servlet + 7 个分析类，共 27 个 Java 文件）
│   ├── pom.xml                    依赖：jakarta.servlet-api 6.0.0 / mysql-connector-j 8.3.0 / gson 2.13.2 / jna 5.13.0
│   └── src/main/java/com/claimcheck/
│       ├── common/                Result / BizException / DbUtil / JsonUtil / WebUtil / FolderPicker
│       ├── filter/CorsFilter.java
│       ├── model/                 Project / CheckRun / Claim / Adjudication
│       ├── dao/                   ProjectDao / RunDao / ClaimDao
│       ├── analyze/               ClaimExtractor（抽 8 类声明 + TREE/CONFLICT）/ Probes（确定性探针）
│       │                          / NumSpec（数量规格）/ RepoContext（仓库文件遍历）/ RepoInspector（自动识别）/ Verifier（一次核验）
│       └── servlet/               Ping / Project / Run / Claim / Stats / Fs
├── frontend/                      Vue 3 + Vite + Element Plus + ECharts
│   └── src/  api/ router/ views/（Projects.vue、RunReport.vue）
├── sql/schema.sql                 4 张表：project / check_run / claim / adjudication
├── docs/                          需求 · 设计 · 架构 · 规则口径 · 演示脚本
├── paper/paper.md                 简化版论文（7 章）
├── assets/architecture.svg        架构图（相对路径引用）
├── AGENTS.md                      给 AI 与协作者的项目约定、坑
├── .env.example                   数据库环境变量示例
└── .gitignore                     忽略 target/dist/node_modules/db.properties/lib
```

## 四、5 分钟跑起来

### 0. 环境

| 依赖 | 版本 | 说明 |
|---|---|---|
| JDK | 17+（实测 21） | Servlet 6 需要 |
| Tomcat | 10.0 / 11（实测 11.0.22） | 必须是 `jakarta.*`，Tomcat 9 跑不了 |
| Maven | 3.8+（实测 3.9.16） | |
| MySQL | 8.0+ / 9.x（实测 9.4） | |
| Node | 18+（实测 25） | 只构建前端时需要 |

### 1. 建库

```bat
cmd /c "mysql -uroot -p你的密码 --default-character-set=utf8mb4 < sql\schema.sql"
```

> 必须用 cmd 的 `<` 重定向或 `--default-character-set=utf8mb4`，PowerShell 5.1 管道喂 UTF-8 中文会报 1064。

### 2. 配数据库连接

```bat
copy backend\src\main\resources\db.properties.example backend\src\main\resources\db.properties
```

改 `db.properties` 里的密码（该文件已被 `.gitignore` 忽略，也可以改用环境变量 `CLAIMCHECK_DB_URL / _USER / _PASSWORD`，环境变量优先）。

### 3. 打后端

```bash
cd backend
mvn -q clean package            # → target/claimcheck.war
```

本机受限环境（`~/.m2` 不可写）可把离线仓库放 `backend/lib/` 再加 `-Dmaven.repo.local=lib`；`lib/` 已被 gitignore，不随仓库分发。

### 4. 部署 + 启动

把 `target/claimcheck.war` 拷进 `%CATALINA_HOME%\webapps\`，启动 Tomcat（或 IDEA 的 Tomcat Server 配置，Application context 填 `/claimcheck`）。探活：

```
http://localhost:8080/claimcheck/api/ping   →   {"code":0,"msg":"ok","data":{"pong":true,...}}
```

### 5. 构建前端

```bash
cd frontend
npm install            # 受限环境用 npm install --ignore-scripts（esbuild 的 postinstall 会被拦）
npm run build          # → dist/
```

单端口部署（推荐演示）：把 `dist/*` 拷到解压后的 `%CATALINA_HOME%\webapps\claimcheck\` 里，访问
**http://localhost:8080/claimcheck/**。前端用 hash 路由、`base:'./'`，接口前缀按当前页面目录自动拼。

开发模式：`npm run dev` → http://localhost:5173 ，`/api` 由 Vite 代理到 `http://localhost:8080/claimcheck`。

### 6. 第一次核验

1. 点「新建项目」：名称随意，仓库路径填本机一个已存在的目录（例如 `C:\...\your-project`），文档路径默认 `README.md`。
2. 要核对「N 条事件」这类记录数，再填被核验项目的 MySQL 地址、用户名、密码（只存在 `claimcheck.project` 表里，接口返回时密码置空，不写代码库）。
3. 保存后点「运行核验」→ 出报告。

### 7. 一键启动脚本（Windows）

项目根目录下三个纯 ASCII 批处理文件（中文说明在本 README）：

| 文件 | 作用 |
|---|---|
| `start.bat` | 双击启动 Tomcat。先探 8080 上 `/api/ping`：已在跑就只开浏览器；首次启动会在同级 `.run-claimcheck` 建 CATALINA_BASE 并拷入 `backend/target/claimcheck.war`；启动后 8 秒自动打开 http://localhost:8080/claimcheck/ |
| `stop.bat` | 停止该 Tomcat 实例 |
| `local.env.bat.example` | 路径不在默认位置时，复制成 `local.env.bat` 覆盖 `CATALINA_HOME` / `JAVA_HOME` / `CATALINA_BASE` / `APP_PORT` / `APP_CONTEXT` |

默认假设 Tomcat 在 `C:\Program Files\Java\apache-tomcat-11.0.22\apache-tomcat-11.0.22`、JDK 在 `C:\Program Files\Java\jdk-21`；不同就用 `local.env.bat` 覆盖，不用改脚本本身。首次启动前需先 `mvn -Dmaven.repo.local=lib clean package` 产出 war。

## 五、接口一览

统一前缀 `/claimcheck/api`，响应体 `{code, msg, data}`，`code=0` 成功；无登录鉴权（本机工具）。

| 方法 | 路径 | 入参 | 出参 |
|---|---|---|---|
| GET | `/ping` | — | `{pong, time}` |
| GET | `/fs/dirs` | `path`（可选，空则列磁盘根） | `{path, parent, dirs:[{name, path}]}`，网页内目录浏览（备选） |
| POST | `/fs/pick` | `{initialPath}` | `{path}`（用户取消为 null）。后端在 JVM 进程内直接调 Windows Shell 的 IFileOpenDialog（JNA + COM，不启子进程），在本机交互桌面的 Tomcat 里有效 |
| GET | `/stats/overview` | — | `{projects, runs, claims, confirmed, refuted, unsure, adjudications}` |
| GET | `/projects` | — | 项目列表（带 `lastRun` 最近一次核验摘要） |
| POST | `/projects` | `{name, repoPath, docPath, dbUrl, dbUser, dbPassword}` | 新项目 |
| GET | `/projects/{id}` | — | 单个项目 |
| PUT | `/projects/{id}` | 同上（`dbPassword` 留空 = 不改） | 更新后的项目 |
| DELETE | `/projects/{id}` | — | 级联删除其 runs / claims / adjudications |
| POST | `/projects/{id}/run` | — | 新 `check_run` 汇总 |
| GET | `/runs?projectId=` | — | 该项目最近 50 次运行 |
| GET | `/runs/{id}` | — | `{run, claims}`（claims 带 evidence 与 adjudications） |
| GET | `/runs/{id}/compare` | — | `{status, baselineRunId, added[], removed[], changed[]}`；status ∈ OK / NO_BASELINE / SELF |
| POST | `/runs/{id}/baseline` | — | 设为项目基线 |
| DELETE | `/runs/{id}` | — | 删除该次运行（若它是基线则同时清空基线） |
| POST | `/claims/{id}/adjudicate` | `{decision: FIX_DOC\|FIX_CODE\|ACCEPT\|CONFIRM, note}` | 新的裁决记录 |

## 六、设计取舍

1. **纯 Servlet 而不是 Spring**：一共 6 个 Servlet、3 个 DAO、7 个分析类，pom 里直接依赖只有 4 个（多出的 `jna` 只用来在进程内调 Windows 的文件夹选择框）。路由用 `@WebServlet` 注解，零魔法，任何一行都能在答辩时讲清。
2. **三态而非二态**：没有证据时写「存疑」（没配库、没有 OpenAPI 规格、探针异常），不把不确定说成证伪。这比「一律通过/不通过」诚实，也让白名单式的判断有处可放。
3. **探针只做确定性事实**：只读文件清单与清单文件（`pom.xml` 与 `package.json`）；只认 OpenAPI 规格算接口数；只对数据库跑 `SHOW TABLES` 与 `SELECT COUNT(*)`；**不执行被核验项目的任何代码**。
4. **`claim_key` 作为跨运行身份**：FILE 用文件名小写，数量类用规则名本身（值变 = 同一条声明的「结论变化」），DATA_COUNT 用 `DATA_COUNT:<noun>`。基线对比按 key 对齐来分「新增/消失/结论变化」。
5. **证据可定位**：每条证据 `{kind: file|probe, path, line, excerpt, detail}`；`file` 类型都带仓库内相对路径和行号。
6. **密钥不进仓库**：`db.properties` 已被 gitignore（只提交 `.example`）；被核验项目的数据库密码存 `claimcheck.project`，列表/详情接口把 `dbPassword` 清空，前端只拿到 `hasDb`。
7. **人工裁决是流程的一部分**：证伪/存疑可以标注 `改文档 / 补代码 / 接受现状 / 确认为真`，追加留痕，不覆盖旧记录。

## 七、已知边界

- 文档里提到的**运行时生成文件 / 被 `.gitignore` 忽略的本地文件**找不到时判「存疑」（本就不入库）；**第三方库内部路径**（`node_modules/...`）因为不扫该目录会被判不存在，属于误报，用「裁决 = 接受现状」处理。
- 引号（`「」`、`『』`、`“”`）内是引用/举例（如「607 个 jar」），不抽取；规则说明表这类“示例不是声明”的段落，用 HTML 注释 `<!-- claimcheck:ignore-start -->` / `<!-- claimcheck:ignore-end -->` 包住，单行加 `<!-- claimcheck:ignore-line -->`。
- `FILE` 只核对名字/路径后缀，不核对内容描述是否与文件实际功能一致。
- `ENDPOINT_COUNT` 优先认 OpenAPI/Swagger 规格；没有规格时退化到数源码里的路由注解（`@GetMapping/@PostMapping/@RequestMapping` 的路径、带路径的 `@WebServlet`）；两者都没有一律存疑（如用 web.xml + BaseServlet 自行分发的项目）。
- `TREE` 按代码块里 `├──` / `└──` 的缩进（每 4 列一级）还原完整相对路径；首行目录名若与仓库根同名则当项目根忽略，不同名（如 `src/`）当树根前缀；非标准缩进的图会还原错。
- `CONFLICT` 只在同一 `claim_key` 两处声称值的区间完全不相交时产生（数量类），判存疑不判证伪；不同话题（如“某只猫有 3 条事件”与“共 41 条事件”）也会被标出，需人工裁决。
- 同一篇文档里同一类声明只取第一次出现（作为主判定）；第二次起不同值另记一条 `CONFLICT`。
- 被核验仓库遍历时跳过 `node_modules / target / dist / release / tmp / .git / .venv / .hana` 等目录。

## 八、许可

课程设计，MIT。被核验仓库只作为只读对象访问，不复制其代码或素材。

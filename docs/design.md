# 系统设计（docs/design.md）

> 项目：基于 Web 的文档声明与代码事实一致性核验系统（ClaimCheck）
> 阶段：D3（2026-12-22）
> 配套：`docs/requirements.md`（D2）、`AGENTS.md`、`paper/paper.md`（D4）

## 1. 整体架构

### 1.1 架构图（Mermaid）

```mermaid
flowchart TB
    subgraph CLIENT["用户浏览器"]
      SP["ClaimCheck 单页应用<br/>Vue 3 + Element Plus + ECharts"]
    end
    subgraph FE["前端 frontend/src"]
      PG["Projects.vue<br/>项目列表 / 新建编辑 / 选择文件夹"]
      RP["RunReport.vue<br/>报告 / 基线对比 / 人工裁决"]
      AX["api/request.ts + api/index.ts<br/>axios 拦截器，全部接口集中定义"]
    end
    subgraph BE["后端 Tomcat 11 · Jakarta Servlet 6 · 上下文 /claimcheck"]
      SV["路由层 @WebServlet<br/>Ping / Project / Run / Claim / Stats / Fs"]
      LG["逻辑层<br/>Verifier（核验编排）· ClaimExtractor（抽声明）· Probes（确定性探针）<br/>RepoContext（仓库遍历）· RepoInspector（自动识别）· FolderPicker（文件夹选择框）"]
      DA["数据层 DAO<br/>ProjectDao · RunDao · ClaimDao"]
    end
    subgraph DB["MySQL 8/9 · claimcheck 库"]
      TB["project · check_run · claim · adjudication"]
    end
    subgraph TARGET["被核验对象（只读，不执行其代码）"]
      FS["本地仓库文件系统<br/>文档 / 源码 / .sql / package.json / pom.xml"]
      DB2["被核验项目 MySQL（可选）<br/>只跑 SHOW TABLES 与 SELECT COUNT(*)"]
    end

    SP --> PG & RP
    PG & RP --> AX
    AX -->|"HTTP  /claimcheck/api/*<br/>响应 {code, msg, data}"| SV
    SV --> LG --> DA --> TB
    LG -.->|只读遍历| FS
    LG -.->|只读查询| DB2
```

### 1.2 技术栈

| 层 | 选型 | 说明 |
|---|---|---|
| 前端 | Vue 3 + TypeScript + Element Plus + ECharts + Vite | hash 路由、`base:'./'`，单端口部署到 Tomcat 上下文 |
| 后端 | Jakarta Servlet 6（纯 Servlet，无 Spring）+ Gson + JDBC + Maven | `@WebServlet` 注解路由，`Result` 统一响应，war 部署 |
| 数据库 | MySQL 8.0+ / 9.x | 4 张表，外键 `ON DELETE CASCADE` |
| 运行 | JDK 17+ / Tomcat 10–11 | 实测 JDK 21、Tomcat 11.0.22、MySQL 9.4 |

### 1.3 一次核验的调用链

1. 前端 `POST /api/projects/{id}/run`。
2. `ProjectServlet` 取项目 → 调 `Verifier.verify(project)`。
3. `Verifier` 读文档（`docPath`，默认 `README.md`），记 `doc_sha256`、`doc_chars`。
4. `ClaimExtractor.extract(text, repoRootName)` 按 8 类句式抽声明，再加 TREE（目录树代码块 ├──/└── 缩进还原）、CONFLICT（同 key 两处声称值区间不相交）、GITIGNORE（x 已被 .gitignore 忽略 / 密钥不入库）三项专项检查（每条：`ruleId`、`claimKey`、`docLine`、`expected`）；引号内、`claimcheck:ignore-*` 区段、疑问句不抽。
5. `RepoContext.files()` 一次遍历仓库文件清单（跳过 `node_modules / .git / target / dist / .hana / samples` 等），全部探针共用。
6. 对每条声明调 `Probes.run(ctx, project, draft)` → 三态结论 + 证据。
7. `RunDao` 写 `check_run`，`ClaimDao` 写 `claim`，回填 `total / confirmed / refuted / unsure / duration_ms`；外加一条内置的 `SECRET_SCAN:repo`（密钥内容扫描，不靠文档声明）。
8. 前端 `GET /api/runs/{id}` 拉 `{run, claims}`；`GET /api/runs/{id}/compare` 与项目基线对齐。

## 2. 模块划分

### 2.1 前端页面与模块

| 页面 / 模块 | 文件 | 职责 |
|---|---|---|
| 项目列表 | `frontend/src/views/Projects.vue` | 全局统计条；项目卡片（最近一次核验摘要）；新建 / 编辑弹窗；「选择文件夹…」调 `/api/fs/pick`，选完用 `/api/fs/inspect` 自动回填项目名、文档路径、数据库连接、技术栈提示；运行核验；删除；历史 |
| 报告页 | `frontend/src/views/RunReport.vue` | 三态筛选（全部 / 证实 / 证伪 / 存疑）；ECharts 环形图；按规则筛选、关键词搜索、只看未裁决；声明卡片（原文行、声称值、实查值、证据 `文件:行号`、行号）；基线对比条（新增 / 消失 / 结论变化）；人工裁决按钮与待处理进度；导出修复清单 Markdown |
| 接口层 | `frontend/src/api/request.ts`、`index.ts` | axios 实例；响应拦截器解包 `{code, msg, data}`，`code!=0` 统一报错提示；全部接口集中在此，页面里不拼 URL |
| 路由 | `frontend/src/router/index.ts` | hash 路由：`/projects`、`/runs/:id` |

### 2.2 后端分层

| 层 | 类 | 职责 |
|---|---|---|
| 路由层（servlet） | `PingServlet` | `GET /api/ping` 探活（`start.bat` 与前端都靠它判断 Tomcat 是否在跑） |
| | `ProjectServlet` | 项目 CRUD、`POST /api/projects/{id}/run` 触发核验；`handle()` 把 `BizException` 转成 `{code,msg}` |
| | `RunServlet` | 运行历史、`GET /api/runs/{id}`（run + claims）、`/compare` 基线比对、设基线、删运行 |
| | `ClaimServlet` | `POST /api/claims/{id}/adjudicate` 人工裁决（只校验 decision ∈ 4 种） |
| | `StatsServlet` | 全局统计条数据 |
| | `FsServlet` | `/api/fs/dirs` 网页目录浏览（备选）、`/api/fs/pick` 调 `FolderPicker`、`/api/fs/inspect` 调 `RepoInspector` |
| 逻辑层（analyze） | `Verifier` | 一次核验的编排：读文档 → 抽取 → 探针 → 写库 |
| | `ClaimExtractor` | 8 类句式抽取 + TREE/CONFLICT/GITIGNORE 专项 + 排除规则（URL、构建目录、外部工具脚本、引号、豁免标记、疑问句、词边界）；数量类用 `NumSpec` 规范（约数/区间/≥≤/中文数字） |
| | `Probes` | 确定性探针（8 类 + TREE 文件系统 / CONFLICT 存疑）；每条产出 `ProbeResult{verdict, actual, evidence[]}`；TECH 带主版本时比依赖实际主版本 |
| | `NumSpec` | 数量声明规格的解析与区间命中（精确 / 约数 ±20% / 区间 / ≥ / ≤） |
| | `SecretScanner` / `GitleaksConfig` | 内置密钥扫描：解析 gitleaks 默认规则表（`secret/gitleaks.toml`）并按 gitleaks 的顺序判定（正则 → 熵 → allowlist → `gitleaks:allow`），命中片段打码 |
| | `RuleVocab` | 词表与句式配置（`rules/vocab.json`）：技术名词正则、数量名词、角色词/停用词/后缀、外部脚本名；改 JSON 即生效 |
| | `ReportExporter` | 导出整份报告：JSON（接 CI / 归档）与自包含 HTML（带样式、可打印） |
| | `RepoContext` | 仓库只读遍历，文件清单共享、单文件限额读取 |
| | `RepoInspector` | 选完文件夹后的只读扫描：项目名、文档路径、`db.properties` 连接、技术栈提示 |
| | `ClaimDraft` / `ProbeResult` | 值对象：待核验声明 / 探针结论与证据 |
| 逻辑层（common / filter） | `FolderPicker` | JVM 进程内 JNA + COM 调 Windows `IFileOpenDialog`（文件夹选择框，不启子进程） |
| | `WebUtil` / `JsonUtil` / `Result` / `BizException` / `DbUtil` | 读 body、路径分段、JSON、统一响应、业务异常、JDBC 连接与驱动加载 |
| | `CorsFilter` | 开发期跨域（前端 5173 → 8080） |
| 数据层（dao） | `ProjectDao` | 项目 CRUD、`setBaseline`；列表/详情把 `dbPassword` 置空 |
| | `RunDao` | 运行写入、查、删、列最近 50 次 |
| | `ClaimDao` | 声明批量写入、按 run 列、追加/读取裁决 |
| 模型（model） | `Project` / `CheckRun` / `Claim` / `Adjudication` | 与 4 张表一一对应的 POJO |

**分层规则**：Servlet 不直接写 SQL，DAO 不碰 HttpServletRequest；分析类不依赖 Servlet，输入是文件路径与文本、输出是值对象。这样 `ClaimExtractor`、`Probes` 可以独立回归：`backend/src/test` 有 61 个 JUnit 5 用例（`NumSpec` / `ClaimExtractor` / `Probes` / `DemoRepoSampleTest`），`mvn test` 即可；其中 `DemoRepoSampleTest` 用仓库自带的 `samples/demo-repo` 把三态分布（37 / 28 / 8 / 1）钉住。

## 3. 数据库设计

### 3.1 ER 图

```mermaid
erDiagram
    project ||--o{ check_run : "1:N 级联删"
    check_run ||--o{ claim : "1:N 级联删"
    claim ||--o{ adjudication : "1:N 级联删"
    project |o..o| check_run : "baseline_run_id 逻辑指向基线"

    project {
        BIGINT project_id PK
        VARCHAR name
        VARCHAR repo_path
        VARCHAR doc_path
        VARCHAR db_url
        BIGINT baseline_run_id
    }
    check_run {
        BIGINT run_id PK
        BIGINT project_id FK
        CHAR doc_sha256
        INT total
        INT confirmed
        INT refuted
        INT unsure
    }
    claim {
        BIGINT claim_id PK
        BIGINT run_id FK
        VARCHAR claim_key
        VARCHAR rule_id
        VARCHAR verdict
        TEXT evidence_json
    }
    adjudication {
        BIGINT adj_id PK
        BIGINT claim_id FK
        VARCHAR decision
        VARCHAR note
    }
```

### 3.2 表结构

#### 3.2.1 `project` 核验项目

| 字段名 | 类型 | 必填 | 说明 |
|---|---|---|---|
| `project_id` | BIGINT PK AUTO_INCREMENT | 是 | 主键 |
| `name` | VARCHAR(64) | 是 | 项目展示名 |
| `repo_path` | VARCHAR(512) | 是 | 被核验仓库的本地绝对路径（只读访问） |
| `doc_path` | VARCHAR(512) | 是 | 文档相对路径（多文档时逗号分隔），默认 `README.md` |
| `db_url` | VARCHAR(512) | 否 | 可选：被核验项目 MySQL 连接（核对「N 条记录」类声明时用） |
| `db_user` | VARCHAR(64) | 否 | 可选 |
| `db_password` | VARCHAR(128) | 否 | 可选；接口返回时置空，编辑时留空表示沿用旧密码 |
| `baseline_run_id` | BIGINT | 否 | 当前锁定的基线运行（逻辑引用 `check_run.run_id`，不设外键避免循环） |
| `created_at` | DATETIME | 是 | 创建时间，默认当前时间 |
| `updated_at` | DATETIME | 是 | 更新时间，ON UPDATE 自动刷新 |

#### 3.2.2 `check_run` 一次核验运行

| 字段名 | 类型 | 必填 | 说明 |
|---|---|---|---|
| `run_id` | BIGINT PK AUTO_INCREMENT | 是 | 主键 |
| `project_id` | BIGINT FK → project | 是 | 所属项目，级联删 |
| `doc_path` | VARCHAR(1024) | 是 | 本次核验的文档（多文档时是逗号分隔的列表） |
| `doc_sha256` | CHAR(64) | 否 | 文档内容 SHA-256，用来判断文档变没变 |
| `doc_chars` | INT | 是 | 正文字符数，默认 0 |
| `total` | INT | 是 | 声明总数，默认 0 |
| `confirmed` | INT | 是 | 证实数，默认 0 |
| `refuted` | INT | 是 | 证伪数，默认 0 |
| `unsure` | INT | 是 | 存疑数，默认 0 |
| `duration_ms` | INT | 是 | 本次核验耗时（毫秒），默认 0 |
| `created_at` | DATETIME | 是 | 运行时间，默认当前时间 |

#### 3.2.3 `claim` 一条声明及核验结论

| 字段名 | 类型 | 必填 | 说明 |
|---|---|---|---|
| `claim_id` | BIGINT PK AUTO_INCREMENT | 是 | 主键 |
| `run_id` | BIGINT FK → check_run | 是 | 所属核验，级联删 |
| `claim_key` | VARCHAR(255) | 是 | 跨运行比对的键（规则见 3.3） |
| `rule_id` | VARCHAR(32) | 是 | `FILE` / `JAR_COUNT` / `TABLE_COUNT` / `ENDPOINT_COUNT` / `DATA_COUNT` / `NPM_SCRIPT` / `ROLE` / `TECH` |
| `claim_text` | VARCHAR(600) | 是 | 声明所在原文行（截到 400 字符） |
| `doc_line` | INT | 否 | 文档原始行号（从 1 开始） |
| `doc_path` | VARCHAR(255) | 否 | 这条声明来自哪份文档（多文档核验时用；内置检查为 NULL） |
| `expected` | VARCHAR(255) | 否 | 文档声称的值（如 `607`、`reset-db.bat`、`vue`） |
| `actual` | VARCHAR(255) | 否 | 探针查到的实际值（如 `69 个`、`存在`、`^3.5.13`） |
| `verdict` | VARCHAR(16) | 是 | `CONFIRMED` 证实 / `REFUTED` 证伪 / `UNSURE` 存疑 |
| `evidence_json` | TEXT | 否 | 证据 JSON 数组：`[{kind, path?, line?, excerpt?, detail?}]`，`kind ∈ file / probe` |
| `created_at` | DATETIME | 是 | 写入时间 |

#### 3.2.4 `adjudication` 人工裁决（只追加不修改）

| 字段名 | 类型 | 必填 | 说明 |
|---|---|---|---|
| `adj_id` | BIGINT PK AUTO_INCREMENT | 是 | 主键 |
| `claim_id` | BIGINT FK → claim | 是 | 被裁决的声明，级联删 |
| `decision` | VARCHAR(16) | 是 | `FIX_DOC` 改文档 / `FIX_CODE` 补代码 / `ACCEPT` 接受现状 / `CONFIRM` 确认为真 |
| `note` | VARCHAR(500) | 否 | 备注 |
| `created_at` | DATETIME | 是 | 裁决时间 |

### 3.3 关键口径

**三态结论**

| verdict | 含义 | 什么时候给 |
|---|---|---|
| `CONFIRMED` | 证实 | 探针拿到与声明一致的确定性事实 |
| `REFUTED` | 证伪 | 探针拿到与声明矛盾的确定性事实（数量不等、找不到文件、源码里没有该角色） |
| `UNSURE` | 存疑 | 缺少可判定的事实来源：没有 OpenAPI 规格、没配数据库、连接失败、探针异常、文件被 `.gitignore` 忽略 |

**claim_key（跨运行对齐的键）**

| 规则 | key 形式 | 示例 |
|---|---|---|
| FILE | `FILE:<文件名小写>` | `FILE:reset-db.bat` |
| JAR_COUNT / TABLE_COUNT / ENDPOINT_COUNT | 规则名本身 | `TABLE_COUNT` |
| DATA_COUNT | `DATA_COUNT:<noun>`，noun ∈ cat / event / volunteer / account | `DATA_COUNT:cat` |
| NPM_SCRIPT | `NPM_SCRIPT:<脚本名>` | `NPM_SCRIPT:dev` |
| ROLE | `ROLE:<标识>` | `ROLE:ADMIN` |
| TECH | `TECH:<字典键>` | `TECH:vue` |

**基线对比**：只取同一 `claim_key` 对齐——本次有、基线没有 → `added`；基线有、本次没有 → `removed`；键相同但 `verdict / expected / actual` 任一变化 → `changed`（附 `fromVerdict / toVerdict` 等）。

## 4. 核心 API 接口设计

### 4.1 约定

- 统一前缀：**`/claimcheck/api`**（Servlet 内部标注 `/api/*`，前缀由 Tomcat 上下文决定；开发期 Vite 把 `/api` 代理到 `http://localhost:8080/claimcheck/api`）。
- 统一响应：`{"code": 0, "msg": "ok", "data": ...}`；`code=0` 成功，非 0 为错误码（400 参数错 / 404 不存在 / 500 服务器错误），`msg` 给人看。
- 无登录鉴权（单用户本机工具）；`Content-Type: application/json; charset=utf-8`。
- 前端 `request.ts` 的响应拦截器直接返回 `data` 字段，非 0 时统一弹出 `msg`。

### 4.2 接口总表

| 方法 | 接口路径 | 功能说明 | 核心请求参数 |
|---|---|---|---|
| GET | `/ping` | 探活 | 无 |
| GET | `/stats/overview` | 全局统计 | 无 |
| GET | `/projects` | 项目列表（带最近一次核验 `lastRun`） | 无 |
| POST | `/projects` | 新建项目 | `{name, repoPath, docPath, dbUrl?, dbUser?, dbPassword?}` |
| GET | `/projects/{id}` | 单个项目 | 路径参数 `id` |
| PUT | `/projects/{id}` | 编辑项目（`dbPassword` 留空 = 沿用旧密码） | 同上 |
| DELETE | `/projects/{id}` | 级联删除项目及其 runs / claims / adjudications | 路径参数 `id` |
| POST | `/projects/{id}/run` | 运行一次核验，返回 `check_run` 汇总 | 路径参数 `id` |
| GET | `/runs?projectId=` | 该项目最近 50 次运行 | 查询参数 `projectId` |
| GET | `/runs/{id}` | 报告详情：`{run, claims}`（claims 含 `evidence` 与 `adjudications`） | 路径参数 `id` |
| DELETE | `/runs/{id}` | 删除运行（若是基线同时清空基线） | 路径参数 `id` |
| GET | `/runs/{id}/compare` | 与项目基线对比 | 路径参数 `id` |
| GET | `/runs/{id}/export?format=json\|html` | 导出整份报告（JSON 给机器读、自包含 HTML 给人看）；带 Content-Disposition 直接下载 | 路径参数 `id`，`format` |
| POST | `/runs/{id}/baseline` | 设为项目基线 | 路径参数 `id` |
| POST | `/claims/{id}/adjudicate` | 人工裁决 | `{decision: FIX_DOC\|FIX_CODE\|ACCEPT\|CONFIRM, note?}` |
| DELETE | `/claims/{claimId}/adjudications/{adjId}` | 撤销一条人工裁决（退错 / 改主意） | 路径参数 |
| POST | `/fs/pick` | 弹 Windows 文件夹选择框（进程内 JNA+COM）；取消时 `path=null` | `{initialPath?}` |
| GET | `/fs/inspect?path=` | 只读识别：项目名、文档路径、数据库连接、技术栈提示 | 查询参数 `path` |
| GET | `/fs/dirs?path=` | 网页内目录浏览（选择框失败的备选） | 查询参数 `path`，空则列磁盘根 |

### 4.3 关键接口请求与响应示例

**新建项目** `POST /api/projects`

```json
// 请求
{"name":"claimcheck","repoPath":"C:\\Users\\xusongming\\Desktop\\claimcheck","docPath":"README.md",
 "dbUrl":"jdbc:mysql://localhost:3306/claimcheck?useUnicode=true&characterEncoding=utf8&serverTimezone=Asia/Shanghai",
 "dbUser":"root","dbPassword":"mysql"}
// 响应
{"code":0,"msg":"ok","data":{"projectId":5,"name":"claimcheck","repoPath":"C:\\Users\\xusongming\\Desktop\\claimcheck",
 "docPath":"README.md","dbUrl":"jdbc:mysql://...","dbUser":"root","dbPassword":null,"hasDb":true,
 "baselineRunId":null,"createdAt":"2026-12-21 17:12:44","updatedAt":"2026-12-21 17:12:44"}}
```

**运行核验** `POST /api/projects/{id}/run`

```json
{"code":0,"msg":"ok","data":{"runId":14,"projectId":5,"projectName":"claimcheck","docPath":"README.md",
 "docSha256":"fd8c22d0e8ceb0eada17ffb092d6c74924e8f7961805743d0200a8153e8e2453","docChars":8534,
 "total":32,"confirmed":31,"refuted":0,"unsure":1,"durationMs":252,
 "createdAt":"2026-12-21 19:53:36","baselineRunId":null,"isBaseline":false}}
```

**报告详情** `GET /api/runs/{id}`

```json
{"code":0,"msg":"ok","data":{
  "run":{"runId":14,"projectId":5,"total":32,"confirmed":31,"refuted":0,"unsure":1,"durationMs":252,"isBaseline":false},
  "claims":[{"claimId":467,"runId":14,"claimKey":"TECH:vue","ruleId":"TECH","docLine":6,
    "claimText":"技术栈：**Vue 3 + Element Plus + ECharts** ／ **Jakarta Servlet 6 ...**",
    "expected":"vue","actual":"^3.5.13","verdict":"CONFIRMED",
    "evidence":[{"kind":"file","path":"frontend/package.json","line":null,"excerpt":null,
      "detail":"package.json 声明依赖 vue = ^3.5.13"}],
    "adjudications":[]}]}}
```

**基线对比** `GET /api/runs/{id}/compare`

```json
{"code":0,"msg":"ok","data":{"runId":14,"baselineRunId":12,"status":"OK",
  "baselineCreatedAt":"2026-12-21 19:53:00",
  "added":[{"claimId":470,"claimKey":"FILE:local.env.bat","ruleId":"FILE","docLine":142,
            "claimText":"| `local.env.bat.example` | ... 复制成 `local.env.bat` ... |",
            "verdict":"UNSURE","expected":"local.env.bat","actual":"被 .gitignore 忽略"}],
  "removed":[],
  "changed":[{"claimId":468,"claimKey":"JAR_COUNT","ruleId":"JAR_COUNT","docLine":171,
              "verdict":"REFUTED","expected":"4","actual":"69 个",
              "fromVerdict":"CONFIRMED","toVerdict":"REFUTED","fromExpected":"68","toExpected":"4",
              "fromActual":"68 个","toActual":"69 个"}]}}
```

`status`：`OK` 有对比结果；`NO_BASELINE` 项目还没设基线；`SELF` 这条运行本身就是基线。

**人工裁决** `POST /api/claims/{id}/adjudicate`

```json
// 请求
{"decision":"ACCEPT","note":"本地生成文件，本就不入库"}
// 响应
{"code":0,"msg":"ok","data":{"adjId":12,"claimId":475,"decision":"ACCEPT",
 "note":"本地生成文件，本就不入库","createdAt":"2026-12-21 20:05:11"}}
```

**选择文件夹** `POST /api/fs/pick`

```json
// 请求
{"initialPath":"C:\\Users\\xusongming\\Desktop"}
// 响应（取消时 data = {"path":null}；成功后附带 repo 供前端自动回填）
{"code":0,"msg":"ok","data":{"path":"C:\\Users\\xusongming\\Desktop\\claimcheck",
 "repo":{"path":"C:\\Users\\xusongming\\Desktop\\claimcheck","ok":true,"name":"claimcheck",
   "docPath":"README.md","docCandidates":["AGENTS.md","README.md"],
   "dbUrl":"jdbc:mysql://localhost:3306/claimcheck?useUnicode=true&characterEncoding=utf8&...",
   "dbUser":"root","dbPassword":"mysql","dbSource":"backend/src/main/resources/db.properties",
   "tech":["Git 仓库"]}}}
```

## 5. 部署与运行

| 环节 | 命令 / 位置 | 说明 |
|---|---|---|
| 建库 | `sql/schema.sql` | `DROP DATABASE IF EXISTS claimcheck` 后建 4 张表；`cmd /c "... < sql\schema.sql"` 或 `--default-character-set=utf8mb4` |
| 配连接 | `backend/src/main/resources/db.properties`（由 `.example` 复制） | 文件被 `.gitignore` 忽略；也可用环境变量 `CLAIMCHECK_DB_URL/_USER/_PASSWORD` 覆盖 |
| 后端 | `cd backend && mvn -Dmaven.repo.local=lib clean package` → `target/claimcheck.war` | 受限环境离线仓库在 `backend/lib/`（已 gitignore） |
| 前端 | `cd frontend && npm run build` → `dist/` | `base:'./'`、hash 路由 |
| 单端口部署 | 把 `dist/*` 拷进解压后的 `webapps/claimcheck/` | 访问 `http://localhost:8080/claimcheck/` |
| 一键脚本 | `start.bat` / `stop.bat` / `local.env.bat.example` | 纯 ASCII 批处理；`start.bat` 先探 `/api/ping`，未跑就在 `.run-claimcheck` 建 CATALINA_BASE 并启动 |

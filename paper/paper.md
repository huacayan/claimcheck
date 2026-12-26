# 文档声明与代码事实一致性核验系统的设计与实现

## 摘要

AI 辅助编程让“代码和文档一起产出”成为常态，但文档中的功能宣称、数量统计、文件路径和脚本命令并不总是与代码仓库一致。本文设计并实现 ClaimCheck：一个面向本地代码仓库的文档声明核验系统。系统从 Markdown 文档中按 8 类规则抽取可验证声明（另有目录树 TREE、文档内矛盾 CONFLICT、忽略规则 GITIGNORE 三项专项检查与内置密钥扫描 SECRET_SCAN，规则取自 gitleaks 默认配置），为每类声明配置确定性探针（文件清单、依赖清单、SQL 建表语句与 INSERT 种子行数、源码标识、OpenAPI 规格或路由注解、被核验项目数据库的 COUNT 查询），给出“证实 / 证伪 / 存疑”三态结论与可定位证据，并支持人工裁决与基线对比。以真实项目 README（21 572 字符）为样本的一次核验得到 79 条声明，其中证实 74 条、证伪 3 条、存疑 2 条，发现文档声称的 607 个 jar 实际只有 68 个、目录树里列的 store 目录不存在等真实问题；另以仓库自带的 37 条声明回归夹具把三态分布钉住。系统前端采用 Vue 3 + Element Plus + ECharts，后端采用纯 Jakarta Servlet 6 + JDBC + Gson，数据库为 MySQL 8/9。

**关键词**：文档一致性；声明核验；确定性探针；证据定位；三态判定；Jakarta Servlet

---

## 目录

- [摘要](#摘要)
- [1 题目](#1-题目)
- [2 绪论](#2-绪论)
  - [2.1 背景与痛点](#21-背景与痛点)
  - [2.2 开发意义](#22-开发意义)
  - [2.3 主要完成的工作（MVP 范围）及暂未实现项](#23-主要完成的工作mvp-范围及暂未实现项)
- [3 系统分析](#3-系统分析)
  - [3.1 目标用户](#31-目标用户)
  - [3.2 核心功能需求（F1–F3）](#32-核心功能需求f1f3)
  - [3.3 核心业务流程（Mermaid）](#33-核心业务流程mermaid)
- [4 系统设计](#4-系统设计)
  - [4.1 整体架构设计（Mermaid）](#41-整体架构设计mermaid)
  - [4.2 模块划分](#42-模块划分)
  - [4.3 数据库表结构](#43-数据库表结构)
  - [4.4 核心 API](#44-核心-api)
- [5 系统实现](#5-系统实现)
  - [5.1 核心界面展示](#51-核心界面展示)
  - [5.2 后端](#52-后端)
  - [5.3 前端](#53-前端)
  - [5.4 核心功能代码说明（节选）](#54-核心功能代码说明节选)
  - [5.5 部署与运行](#55-部署与运行)
- [6 系统测试与验证](#6-系统测试与验证)
  - [6.1 测试环境](#61-测试环境)
  - [6.2 真实样本：一份真实项目的 README.md](#62-真实样本一份真实项目的-readmemd)
    - [6.2.1 自带回归夹具：samples/demo-repo](#621-自带回归夹具samplesdemo-repo)
  - [6.3 基线对比测试](#63-基线对比测试)
  - [6.4 边界与人工裁决](#64-边界与人工裁决)
  - [6.5 自动化测试](#65-自动化测试)
  - [6.6 性能](#66-性能)
- [7 总结与展望](#7-总结与展望)
  - [7.1 MVP 完成情况（诚实复盘）](#71-mvp-完成情况诚实复盘)
  - [7.2 AI 协作踩坑与后续改进方向](#72-ai-协作踩坑与后续改进方向)

---

## 1 题目

| 项目 | 内容 |
|---|---|
| 论文题目 | 文档声明与代码事实一致性核验系统的设计与实现 |
| 姓名 | 许松铭 |
| 学号 | 241304041 |
| 班级 | 24 计算机班 |
| 仓库地址 | https://github.com/huacayan/claimcheck |
| 完成日期 | 2026 年 12 月 |

---

## 2 绪论

### 2.1 背景与痛点

在 AI 辅助开发的工作流中，README.md、AGENTS.md 和设计文档通常与代码由同一次生成过程产出。文档描述了“支持哪些功能”“有多少接口”“有几张表”“双击某个脚本即可运行”，但这些声明落笔时并未逐条对照仓库事实。一旦文档落后于代码或被夸大，阅读者（评审者、合作开发者、答辩教师）只能靠人工翻代码逐条核对，成本高且容易遗漏。

2026 年 11 月的一篇预印本研究（arXiv:2611.29916）检查了 3,346 个开源项目里 3,602 份上下文文件（AGENTS.md 等）中的 41,090 条路径声明和 184 条依赖规则：约 5% 的路径声明指向代码里找不到的路径（作者估计真正算错的约 2.2%，与 README 的 3.5% 接近）；184 条依赖规则里有 33 条（18%）在写下当天就已与代码不符。这说明“文档声称与实际实现是否一致”是一个真实且被关注的问题，但目前缺少可直接使用的工具。

现有的相近工具各有侧重：gitleaks / TruffleHog 一类扫描仓库中的密钥泄露；oasdiff 一类比较两份 OpenAPI 规格之间的破坏性变更；Markdown 链接检查器只管死链。**没有人把自然语言文档中的可验证声明抽出来，逐条拿仓库和数据库的事实对质并给出可定位的证据**，这正是本文要补的空白。

### 2.2 开发意义

- **工程价值**：把“文档是否可信”从主观印象变成一份可复查的证据清单。每条结论都落到仓库内相对路径、行号或实际值，评审者与作者能当场复核，不必依赖“读起来像真的”。
- **流程价值**：核验结果可作为交付前的自检门禁；配合基线与人工裁决，改完文档或代码后能自动列出“修复清单”，形成可重复的闭环。
- **方法与教学价值**：系统刻意不调用大模型、不执行被核验项目的代码，全部使用确定性探针与原生 SQL，任何一行都能在答辩时讲清楚，适合作为软件工程实训与本科毕业设计的最小可行产品（MVP）。

### 2.3 主要完成的工作（MVP 范围）及暂未实现项

本次完成的工作：

1. 定义了 8 类可验证声明（FILE、JAR_COUNT、TABLE_COUNT、ENDPOINT_COUNT、DATA_COUNT、NPM_SCRIPT、ROLE、TECH）及其抽取规则和跨运行身份键（claim_key），并补充目录树（TREE）、文档内矛盾（CONFLICT）与忽略规则（GITIGNORE）三项专项检查，再加一项内置的密钥内容扫描（SECRET_SCAN，不靠文档声明）。
2. 为每类声明实现确定性探针：只读文件系统、只读依赖清单与建表语句、在种子脚本里数 `INSERT INTO` 的元组、只读被核验项目数据库的 `SHOW TABLES` 与 `SELECT COUNT(*)`，不执行被核验项目的任何代码。
3. 提出“证实 / 证伪 / 存疑”三态判定口径：拿不到确定性证据时输出存疑，不猜测。
4. 实现单页 Web 系统：项目登记、核验报告、证据展示、人工裁决（改文档 / 补代码 / 接受现状 / 确认为真）、基线对比（新增 / 消失 / 结论变化）、报告导出（Markdown / HTML / JSON）。
5. 以一份真实项目的 README 为样本完成验证，并构造小样例验证基线对比的正确性。

暂未实现项（本次 7 天实训的“不做清单”，也作为后续毕设的扩展方向）：登录与角色权限、远程仓库克隆 / 代码托管平台 API 拉取、大模型语义审查、依赖漏洞 / SBOM / 许可证扫描、CI / Webhook 自动触发与定时任务、文件内容级审查、多语言文档、移动端适配与数据大屏、支付 / 分享。

---

## 3 系统分析

### 3.1 目标用户

| 角色 | 说明 | 核心诉求 |
|---|---|---|
| 项目评审者（教师 / 验收人） | 要在答辩或验收前判断文档所写是否属实 | 一眼看到证伪清单，能点开证据定位到文件和行号 |
| 项目作者（开发者） | 交付前自检、修文档漂移；改完验证修复效果 | 一次点击出报告；基线对比直接给修复清单 |

MVP 阶段按**单用户本机工具**实现，不做登录与权限；操作者同时是上述两类用户。

### 3.2 核心功能需求（F1–F3）

| 编号 | 模块名 | 功能描述 | 优先级 |
|---|---|---|---|
| F1 | 项目登记与声明核验 | 登记本地仓库路径与文档路径（可用「选择文件夹…」调系统文件夹选框，失败退回网页目录浏览，可选配数据库连接）；点「运行核验」后从文档抽取 8 类可验证声明与 TREE / CONFLICT / GITIGNORE 专项声明，另加一条内置的密钥扫描（SECRET_SCAN），逐条执行确定性探针，把结论与证据写入数据库 | P0 |
| F2 | 核验报告、裁决与导出 | 报告页展示三态统计、环形图与声明卡片（原文、声称值、实查值、证据、行号），支持按结论/规则筛选与搜索；每条声明可记一条裁决：改文档 / 补代码 / 接受现状 / 确认为真，可附备注，追加留痕（可撤销误操作）；可导出修复清单 Markdown 与整份报告（HTML / JSON，含基线对比） | P0 |
| F3 | 基线对比与修复清单 | 把某次核验设为项目基线；修改文档或代码后重新核验，自动与基线对齐，列出新增、消失、结论变化的声明 | P0 |

非功能要求：探针只做事实查询、不调用大模型、不执行被核验项目代码（确定性）；每条结论带 `file` 或 `probe` 类型证据，`file` 必须给出仓库内相对路径与行号（可追溯）；数据库配置只存本机、接口返回时清空密码（安全）；后端一个 war、依赖仅 4 个 jar，前端静态文件同上下文单端口部署（易部署）。

### 3.3 核心业务流程（Mermaid）

```mermaid
graph TD
    A["打开核验项目页"] --> B["新建或选择项目：仓库路径 + 文档路径"]
    B --> C["点击运行核验"]
    C --> D["读取文档并抽取声明"]
    D --> E["逐条执行探针"]
    E --> E1["文件清单 / 依赖清单"]
    E --> E2["INSERT 元组 / 在线库 COUNT"]
    E --> E3["OpenAPI 或路由注解"]
    E1 --> F["写入 check_run 与 claim"]
    E2 --> F
    E3 --> F
    F --> G["报告页：三态统计与证据"]
    G --> H{"对证伪 / 存疑声明做裁决？"}
    H -->|"是"| I["记录裁决：改文档 / 补代码 / 接受现状 / 确认为真"]
    I --> G
    G --> J["设为基线"]
    J --> K["修改后重新核验"]
    K --> L["与基线对比：新增 / 消失 / 结论变化"]
    L --> G
```

---

## 4 系统设计

### 4.1 整体架构设计（Mermaid）

```mermaid
graph TD
    subgraph 浏览器
      SP["单页应用 Vue 3 + Element Plus"]
    end
    subgraph 前端 src
      PG["Projects.vue"]
      RP["RunReport.vue"]
      AX["api/request.ts / index.ts"]
    end
    subgraph 后端 Servlet 6
      SV["路由层 @WebServlet"]
      LG["逻辑层 Verifier / Probes"]
      DA["数据层 DAO"]
    end
    subgraph MySQL 8/9
      TB["project / check_run / claim / adjudication"]
    end
    subgraph 被核验对象 只读
      FS["仓库文件系统"]
      DB2["项目 MySQL 可选"]
    end
    SP --> PG
    SP --> RP
    PG --> AX
    RP --> AX
    AX -->|"HTTP /claimcheck/api/*"| SV
    SV --> LG
    LG --> DA
    DA --> TB
    LG -.->|"只读遍历"| FS
    LG -.->|"只读查询"| DB2
```

一次核验的主流程：前端 `POST /api/projects/{id}/run` → `ProjectServlet` 调 `Verifier.verify(project)` → 读文档并记 `doc_sha256` / `doc_chars` → `ClaimExtractor.extract(text, repoRootName)` 抽声明（含 TREE / CONFLICT / GITIGNORE）→ `RepoContext.files()` 一次遍历仓库文件清单 → 对每条声明调 `Probes.run(ctx, project, draft)` → 写 `check_run` / `claim` → 汇总 total / confirmed / refuted / unsure（末尾再加一条内置的 `SECRET_SCAN:repo` 密钥内容扫描）。项目的文档路径可以写多份（`README.md, AGENTS.md, docs/design.md`），此时每份文档各自抽取、`claim_key` 前带文档路径前缀。

版本与环境：前端 Vue 3 + TypeScript + Element Plus + ECharts + Vite；后端 Jakarta Servlet 6（纯 Servlet，无 Spring）+ Gson + JDBC + Maven；数据库 MySQL 8.0+/9.x，4 张表、外键级联；运行环境 JDK 17+、Tomcat 10–11（实测 JDK 21、Tomcat 11.0.22、MySQL 9.4）。

### 4.2 模块划分

前端（`frontend/src`）：

| 模块 | 文件 | 职责 |
|---|---|---|
| 项目列表 | `views/Projects.vue` | 全局统计条；项目卡片（最近一次核验摘要）；新建 / 编辑弹窗；「选择文件夹…」调 `/api/fs/pick`，选完用 `/api/fs/inspect` 自动回填项目名、文档路径、数据库连接、技术栈提示；运行核验、删除、历史 |
| 报告页 | `views/RunReport.vue` | 三态筛选、ECharts 环形图、声明卡片（原文、声称值、实查值、证据 `文件:行号`）、基线对比条（新增 / 消失 / 结论变化）、人工裁决按钮 |
| 接口层 | `api/request.ts`、`api/index.ts` | axios 实例；响应拦截器解包 `{code, msg, data}`，`code!=0` 统一报错；全部接口集中定义 |
| 路由 | `router/index.ts` | hash 路由：`/projects`、`/runs/:id` |

后端（`backend/src/main/java/com/claimcheck`）：

| 层 | 类 | 职责 |
|---|---|---|
| 路由层 | `PingServlet` / `ProjectServlet` / `RunServlet` / `ClaimServlet` / `StatsServlet` / `FsServlet` | `@WebServlet` 注解路由；解析 pathInfo 与参数，调逻辑层或 DAO；`handle()` 统一把 `BizException` 转成 `{code,msg}` |
| 逻辑层 | `Verifier` | 一次核验的编排：读文档 → 抽取 → 探针 → 写库 |
| | `ClaimExtractor` / `NumSpec` | 8 类句式 + TREE/CONFLICT/GITIGNORE 专项抽取与排除规则；数量规格的解析与区间命中 |
| | `Probes` | 确定性探针；每条产出 `ProbeResult{verdict, actual, evidence[]}` |
| | `RepoContext` / `RepoInspector` | 仓库只读遍历（文件清单共享）；选完文件夹后的自动识别 |
| | `FolderPicker` | JVM 进程内 JNA + COM 调 Windows `IFileOpenDialog`（不启动子进程） |
| 公共层 | `Result` / `BizException` / `JsonUtil` / `WebUtil` / `DbUtil` / `CorsFilter` | 统一响应、业务异常、JSON、读 body 与路径分段、JDBC 连接、开发期跨域 |
| 数据层 | `ProjectDao` / `RunDao` / `ClaimDao` | 项目 CRUD 与基线、运行写入查询删除、声明批量写入与裁决追加 |
| 模型 | `Project` / `CheckRun` / `Claim` / `Adjudication` | 与 4 张表一一对应的 POJO |

分层规则：Servlet 不直接写 SQL，DAO 不碰 `HttpServletRequest`；分析类不依赖 Servlet，输入是文件路径与文本、输出是值对象，可独立回归。

### 4.3 数据库表结构

数据库 `claimcheck`，共 4 张表，外键 `ON DELETE CASCADE`。

#### 4.3.1 `project` 核验项目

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
| `created_at` | DATETIME | 是 | 创建时间 |
| `updated_at` | DATETIME | 是 | 更新时间（ON UPDATE 自动刷新） |

#### 4.3.2 `check_run` 一次核验运行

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
| `created_at` | DATETIME | 是 | 运行时间 |

#### 4.3.3 `claim` 一条声明及核验结论

| 字段名 | 类型 | 必填 | 说明 |
|---|---|---|---|
| `claim_id` | BIGINT PK AUTO_INCREMENT | 是 | 主键 |
| `run_id` | BIGINT FK → check_run | 是 | 所属核验，级联删 |
| `claim_key` | VARCHAR(255) | 是 | 跨运行比对的键 |
| `rule_id` | VARCHAR(32) | 是 | `FILE` / `JAR_COUNT` / `TABLE_COUNT` / `ENDPOINT_COUNT` / `DATA_COUNT` / `NPM_SCRIPT` / `ROLE` / `TECH` / `TREE` / `CONFLICT` / `GITIGNORE` / `SECRET_SCAN`（内置检查） |
| `claim_text` | VARCHAR(600) | 是 | 声明所在原文行（截到 400 字符） |
| `doc_line` | INT | 否 | 文档原始行号（从 1 开始） |
| `doc_path` | VARCHAR(255) | 否 | 这条声明来自哪份文档（多文档核验时用；内置检查为 NULL） |
| `expected` | VARCHAR(255) | 否 | 文档声称的值 |
| `actual` | VARCHAR(255) | 否 | 探针查到的实际值 |
| `verdict` | VARCHAR(16) | 是 | `CONFIRMED` 证实 / `REFUTED` 证伪 / `UNSURE` 存疑 |
| `evidence_json` | TEXT | 否 | 证据 JSON 数组 `[{kind, path?, line?, excerpt?, detail?}]` |
| `created_at` | DATETIME | 是 | 写入时间 |

#### 4.3.4 `adjudication` 人工裁决

| 字段名 | 类型 | 必填 | 说明 |
|---|---|---|---|
| `adj_id` | BIGINT PK AUTO_INCREMENT | 是 | 主键 |
| `claim_id` | BIGINT FK → claim | 是 | 被裁决的声明，级联删 |
| `decision` | VARCHAR(16) | 是 | `FIX_DOC` 改文档 / `FIX_CODE` 补代码 / `ACCEPT` 接受现状 / `CONFIRM` 确认为真 |
| `note` | VARCHAR(500) | 否 | 备注 |
| `created_at` | DATETIME | 是 | 裁决时间 |

#### 4.3.5 ER 图

```mermaid
graph TD
    project["project 核验项目"] -->|"1:N 级联删"| check_run["check_run 核验运行"]
    check_run -->|"1:N 级联删"| claim["claim 声明"]
    claim -->|"1:N 级联删"| adjudication["adjudication 人工裁决"]
    project -.->|"baseline_run_id 逻辑指向基线"| check_run
```

`claim_key` 约定：FILE → `FILE:<小写文件名>`；数量类 → 规则名本身（如 `TABLE_COUNT`）；DATA_COUNT → `DATA_COUNT:<noun>`；NPM_SCRIPT → `NPM_SCRIPT:<脚本名>`；ROLE → `ROLE:<标识>`；TECH → `TECH:<字典键>`；TREE → `TREE:<相对路径小写>`；CONFLICT → `CONFLICT:<原 key>`；GITIGNORE → `GITIGNORE:<文件名小写>` 或 `GITIGNORE:secrets`。基线对比按 `claim_key` 对齐，分「新增 / 消失 / 结论变化」。

### 4.4 核心 API

统一前缀 `/claimcheck/api`（Servlet 标注 `/api/*`，前缀由 Tomcat 上下文决定）；响应体 `{code, msg, data}`，`code=0` 成功，非 0 为错误码（400 / 404 / 500）；无登录鉴权（单用户本机工具）。

| 方法 | 接口路径 | 功能说明 | 核心请求参数 |
|---|---|---|---|
| GET | `/ping` | 探活 | 无 |
| GET | `/stats/overview` | 全局统计（项目、核验次数、三态累计、裁决数） | 无 |
| GET | `/projects` | 项目列表（带最近一次核验 `lastRun`） | 无 |
| POST | `/projects` | 新建项目 | `{name, repoPath, docPath, dbUrl?, dbUser?, dbPassword?}` |
| GET | `/projects/{id}` | 单个项目 | 路径参数 `id` |
| PUT | `/projects/{id}` | 编辑项目（`dbPassword` 留空 = 沿用旧密码） | 同上 |
| DELETE | `/projects/{id}` | 级联删除项目及其 runs / claims / adjudications | 路径参数 `id` |
| POST | `/projects/{id}/run` | 运行一次核验，返回 `check_run` 汇总 | 路径参数 `id` |
| GET | `/runs?projectId=` | 该项目最近 50 次运行 | 查询参数 `projectId` |
| GET | `/runs/{id}` | 报告详情：`{run, claims}`（claims 含 `evidence` 与 `adjudications`） | 路径参数 `id` |
| GET | `/runs/{id}/compare` | 与项目基线对比，返回 `{added, removed, changed, status}` | 路径参数 `id` |
| GET | `/runs/{id}/export` | 导出整份报告（`format=json` 给机器读，其余给自包含 HTML，含基线对比），带 `Content-Disposition` | 路径参数 `id`、`format` |
| POST | `/runs/{id}/baseline` | 设为项目基线 | 路径参数 `id` |
| DELETE | `/runs/{id}` | 删除运行（若是基线同时清空基线） | 路径参数 `id` |
| POST | `/claims/{id}/adjudicate` | 人工裁决 | `{decision: FIX_DOC\|FIX_CODE\|ACCEPT\|CONFIRM, note?}` |
| DELETE | `/claims/{claimId}/adjudications/{adjId}` | 撤销一条人工裁决（退错 / 改主意） | 路径参数 |
| POST | `/fs/pick` | 弹 Windows 文件夹选择框（进程内 JNA+COM）；取消时 `path=null`，成功附带 `repo` 自动识别 | `{initialPath?}` |
| GET | `/fs/inspect?path=` | 只读识别：项目名、文档路径、数据库连接、技术栈提示 | 查询参数 `path` |
| GET | `/fs/dirs?path=` | 网页内目录浏览（选择框失败时的备选） | 查询参数 `path` |

返回约定：列表直接是数组；报告详情 `{run, claims}`；对比 `{runId, baselineRunId, added[], removed[], changed[], status ∈ OK|NO_BASELINE|SELF}`；项目对象的 `dbPassword` 恒为 null，用 `hasDb` 表示是否配了库。

---

## 5 系统实现

### 5.1 核心界面展示

系统为单页 Web 应用：前端 `dist` 与后端 war 同上下文部署，一个端口即可访问。下面三张截图取自本机真实运行的实例，数据库已灌入演示数据。

![图 5-1 项目列表页](./assets/01-home.png)

图 5-1 项目列表页：顶部为全局统计（项目数、核验次数、声明总数与三态分布），下方是项目卡片，展示仓库路径、文档路径与最近一次核验的三态摘要；支持按名称/路径/文档搜索与状态筛选，右上「新建项目」是登记入口。

![图 5-2 核验报告页（含基线对比）](./assets/02-demo.png)

图 5-2 核验报告页：以 TNR 流浪猫救助档案项目为例，一次核验共抽取 79 条声明（证实 74 / 证伪 3 / 存疑 2）；顶部是三态统计与环形图，下方给出覆盖率提示与相对基线的「新增 / 消失 / 结论变化」，每条声明都能展开原文、声称值、实查值与证据所在文件行号。

![图 5-3 声明卡片与证据](./assets/03-report.png)

图 5-3 声明卡片与证据：以自带回归样例 `samples/demo-repo` 的一次核验为例（37 条：证实 28 / 证伪 8 / 存疑 1），可按结论与规则筛选、按关键词搜索、只看未裁决；每条卡片给出探针实查值与 `文件:行号` 证据，并可记录人工裁决、导出修复清单或整份报告（HTML / JSON）。

### 5.2 后端

后端为 Maven war 工程（Java 17、`finalName=claimcheck`），`pom.xml` 依赖仅 `jakarta.servlet-api 6.0.0 (provided)`、`mysql-connector-j 8.3.0`、`gson 2.13.2`、`jna 5.13.0`（后者用于在进程内调用 Windows 文件夹选择框）。Servlet 用 `@WebServlet` 注解注册（无 web.xml），CORS 与编码由 `@WebFilter("/*") CorsFilter` 处理；统一响应 `Result{code,msg,data}`，异常经 `BizException` 映射为业务码。

内置密钥扫描由 `SecretScanner` + `GitleaksConfig` 实现：读 gitleaks 默认规则表，命中打码；它不靠文档声明，每次核验固定写一条 `SECRET_SCAN:repo`。

### 5.3 前端

Vue 3 + Vite + Element Plus + ECharts + Axios，hash 路由（`/projects`、`/runs/:id`）。`Projects.vue` 负责项目登记与运行；`RunReport.vue` 负责统计卡片、环形图、过滤、声明卡片、证据、裁决弹窗与基线对比。`request.ts` 的拦截器把 `{code,msg,data}` 拆成 `data` 或抛出 `msg`；`resolveBaseURL()` 在开发期用 `/api`（Vite 代理），生产期按当前页面路径拼 `api`，因此部署在 `/claimcheck/` 上下文下亦可工作。

### 5.4 核心功能代码说明（节选）

下面从核验主循环、表数量探针和基线对比三处各摘一段关键逻辑（合计约 30 行），对应系统里「抽声明 → 跑探针 → 写结论 → 比对基线」这条主线。

```java
// Verifier：一次核验的主循环
for (ClaimDraft d : drafts) {
    ProbeResult r = Probes.run(ctx, project, d);
    Claim c = new Claim();
    c.runId = runId; c.claimKey = d.claimKey; c.ruleId = d.ruleId;
    c.claimText = d.claimText; c.docLine = d.docLine;
    c.expected = d.expected; c.actual = r.actual; c.verdict = r.verdict;
    c.evidenceJson = JsonUtil.GSON.toJson(r.evidence);
    claimDao.insert(c);
    // 计数 confirmed / refuted / unsure
}
```

```java
// Probes：表数量探针（按表名去重，记录 文件:行号）
Matcher m = Pattern.compile("(?i)CREATE\\s+TABLE\\s+(?:IF\\s+NOT\\s+EXISTS\\s+)?[`\"\\[]?([A-Za-z0-9_]+)").matcher(text);
while (m.find()) {
    String name = m.group(1).toLowerCase();
    if (!tables.containsKey(name)) tables.put(name, new String[]{f, String.valueOf(1 + countLines(text, m.start()))});
}
```

```java
// RunServlet：基线对比的核心判定
if (b == null) added.add(item(c));
else if (!Objects.equals(b.verdict, c.verdict)
      || !Objects.equals(b.expected, c.expected)
      || !Objects.equals(b.actual, c.actual)) changed.add(item(c));   // 带 from/to
// 基线有、本次没有 → removed
```

### 5.5 部署与运行

运行环境：JDK 17+（实测 21.0.1）、Tomcat 10–11（实测 11.0.22，Jakarta Servlet 6）、MySQL 8.0+/9.x（实测 9.4）、Node 18+（仅前端构建需要，实测 25.2）；浏览器用较新的 Chrome / Edge 即可。

1. `cmd /c "mysql -uroot -p*** --default-character-set=utf8mb4 < sql\schema.sql"` 建库。
2. 复制 `backend/src/main/resources/db.properties.example` 为 `db.properties` 并填写连接（或设置环境变量 `CLAIMCHECK_DB_URL/_USER/_PASSWORD`）。
3. `cd backend && mvn clean package` → `target/claimcheck.war`。
4. 将 war 放入 `%CATALINA_HOME%\webapps\`，启动 Tomcat 11；访问 `/claimcheck/api/ping` 确认。
5. `cd frontend && npm install && npm run build`，把 `dist/*` 拷进 `webapps/claimcheck/`，访问 `http://localhost:8080/claimcheck/`。
6. 使用：项目页新建项目 → 点「运行核验」→ 报告页看三态统计与声明卡片 → 点「证伪」过滤 → 打开任意一条看证据 → 点「裁决」记处理意见 → 设为基线 → 修改文档后再核验，顶部出现基线对比。
7. 访问地址：`http://localhost:8080/claimcheck/`；本工具是单用户本机工具，无登录与演示账号。演示可直接选仓库自带的 `samples/demo-repo`，或先执行 `sql/demo-data.sql` 造几条项目记录。

---

## 6 系统测试与验证

### 6.1 测试环境

Windows 11、JDK 21、Tomcat 11.0.22、MySQL 9.4、Maven 3.9.16、Node 25.2。后端以 `mvn clean package` 构建为 `claimcheck.war` 部署于 `/claimcheck` 上下文；前端 `vite build` 后拷入 webapp 根，浏览器访问 `http://localhost:8080/claimcheck/`。

### 6.2 真实样本：一份真实项目的 README.md

样本为一份真实项目的 `README.md`（21 572 字符，357 行）。核验结果（2026-12-23 复测）：

| 指标 | 值 |
|---|---|
| 声明总数 | 79 |
| 证实 | 74 |
| 证伪 | 3 |
| 存疑 | 2 |
| 用时 | 约 2–4 秒（实测 2.4 s，冷启动 3.8 s；含 222 条 gitleaks 规则扫描） |

证伪条目中发现的实际不一致：

1. **jar 数量与体积**：文档写 `607 个 jar / 23MB`，探针在 `lib` 目录数到 **68 个 / 21.4MB**（数量差近十倍）。
2. **目录树里列的目录不存在**：`frontend/src/store/`（`TREE` 证伪）。
3. 另有一条 `client.mjs` 被抽取为文件声明，实为 `node_modules` 内 vite 文件，探针按项目文件判为不存在——属于已知误报，可用裁决「接受现状」处理。

27 条目录树 `TREE` 声明里 26 条证实、1 条证伪，并把 `backend/pom.xml` 这类层级路径按缩进栈还原到完整相对路径再比对。

需要说明的是 DATA_COUNT：文档写 `灌完后：15 只猫 / 41 条事件 / 6 名志愿者 / 3 个账号`，这是对种子数据规模的陈述。探针据此去数 `sql/data.sql` 的 `INSERT INTO` 元组（cat 15、event 41、volunteer 6）和 `schema.sql` 的 `sys_user`（3），四条全部证实；同时在证据里附上在线库 `SELECT COUNT(*)` 的结果（19 / 39 / 10 / 7），并注明“可能已被后续操作修改，仅作参考”。

存疑 2 条：`45 个接口` —— 仓库没有 OpenAPI/Swagger 规格，也没有可数的路由级注解（该项目用 web.xml + BaseServlet 自行分发，探针只在证据里写上“web.xml url-pattern 若干条，但 servlet 注册不等于接口数”）；另一条是 `CONFLICT`：文档第 426 行写 `45 个接口`、第 428 行写 `34 个接口`——同一文档内两处声称区间不相交，标存疑交人工裁决。（“删一只有 3 条事件的猫”这类实例描述不参与总量比对，所以未产生第二条矛盾。）

证实条目包括：`TABLE_COUNT=5`（`sql/schema.sql` 的 5 条 `CREATE TABLE`）、`ROLE:ADMIN/ZONE_ADMIN/VOLUNTEER`（剔注释后命中的字面量/常量）、`TECH:vue/element-plus/echarts/pinia/vite/mysql/maven/gson/servlet/tomcat`（带主版本的 Vue 3、MySQL 8、Servlet 6 均与依赖主版本一致）、`NPM_SCRIPT:dev/build`、`TREE` 26 条、以及 `pom.xml`、`web.xml`、`db.properties`、`schema.sql`、`dev-server.mjs` 等文件；另外内置的 `SECRET_SCAN:repo` 也给了证实（工作区文本文件里没扫到疑似密钥）。

补充说明：该样本上一轮（2026-12-21）曾报出 6 个 `.bat` 脚本不存在；之后样本仓库补齐了这些脚本，本轮复测已全部证实（多 11 条证实），数字变化正好验证了“改完再核一次”的基线对比闭环。

#### 6.2.1 自带回归夹具：samples/demo-repo

仓库内自带一份故意写错的最小仓库（不参与本工具自检扫描）：3 张表却写「4 张表」、缺少 `docs/api.md` 与 `reset-db.bat`、只有 `@WebServlet` 所以「4 个接口」存疑、声称 `local.env` 已被 `.gitignore` 忽略而规则里只有 `*.log`。核验得到 **37 条声明，证实 28 / 证伪 8 / 存疑 1**；JUnit 用例 `DemoRepoSampleTest` 把这一分布钉死，作为回归门禁。

### 6.3 基线对比测试

构造小样例仓库（`sql/schema.sql` 两张表、`package.json`、`README.md` 7 条声明）。第一次核验为基线，随后把 README 中“3 个接口”改为“4 个接口”并新增一个文件引用，再核验。`GET /api/runs/{id}/compare` 返回：`added` 1 条（新增的文件声明）、`changed` 1 条（`ENDPOINT_COUNT` 的 expected 从 3 → 4）、`removed` 0 条。验证了基线对齐算法（按 `claimKey`）的正确性。

### 6.4 边界与人工裁决

- 数据源边界：有种子脚本时 DATA_COUNT 按 `INSERT` 元组判定（在线库只作参考证据）；无种子脚本且未配数据库时返回 UNSURE。
- 无 package.json 时 NPM_SCRIPT 与前端 TECH 判 UNSURE；有 package.json 但在 scripts/依赖中缺失时判 REFUTED。
- 人工裁决接口 `POST /api/claims/{id}/adjudicate` 追加记录；报告页每条声明可多次裁决并全部展示。
- 重复运行同一文档：除耗时外，三态分布完全一致（样本补齐脚本前为 77/72/3/2，补齐后为 79/74/3/2，各自多次重跑都一致），验证探针的确定性。

### 6.5 自动化测试

`backend/src/test` 共 61 个 JUnit 5 用例（`NumSpecTest` 7、`ClaimExtractorTest` 20、`ProbesTest` 17、`SecretScannerTest` 9、`VerifierDocsTest` 4、`ReportExporterTest` 3、`DemoRepoSampleTest` 1），不连数据库、不启 Tomcat，`mvn test` 即可；`.github/workflows/ci.yml` 在 push / PR 时跑 `mvn test` → `mvn package` 与前端 `npm ci` → `npm run build`。

### 6.6 性能

一次核验（79 条声明，含 4 次种子脚本计数与 4 次在线库 COUNT 查询）耗时约 2–4 秒（实测 2.4–3.8 s，其中 gitleaks 规则扫描约 2–3 s）；`RepoContext` 一次遍历即可被所有探针复用，被核验仓库（排除 node_modules/target 后）遍历约 0.1 s。前端报告页首屏渲染 < 1 秒。

---

## 7 总结与展望

### 7.1 MVP 完成情况（诚实复盘）

本文围绕“文档声称与代码事实是否一致”这一问题，完成了从声明分类、规则抽取、确定性探针、三态判定、证据模型到基线对比与人工裁决的闭环系统，并在真实项目 README 上验证出实际不一致（jar 数量与体积、目录树里的不存在目录等），另以自带夹具钉住三态分布作回归门禁。系统只使用 Servlet、JDBC、Gson、JNA 与原生 SQL，全部逻辑透明、可逐行讲解。

按 2.3 的 MVP 边界，本次完成的是单用户本机工具：项目登记与核验、报告与证据、人工裁决、基线对比、报告导出（HTML / JSON）；登录与角色权限、远程仓库克隆、大模型语义审查、依赖漏洞 / SBOM / 许可证扫描、CI / Webhook 自动触发、文件内容级审查、多语言文档、移动端与大屏均未实现。

已知局限：

- 只覆盖 8 类可机检的声明（另加目录树、文档内矛盾、忽略规则三项专项检查）；描述性、功能性的文字（如“支持三角色权限”中的“权限”语义）不在覆盖范围。
- `GITIGNORE` 只比对 `.gitignore` 规则能否覆盖该名字（含 `!` 反选、顺序生效），不读文件内容；「密钥不入库」只按文件名判断。
- `SECRET_SCAN` 的规则表读 gitleaks 默认配置（222 条，MIT），按 gitleaks 的顺序判定（正则 → 捕获组 → Shannon 熵 → allowlist → `gitleaks:allow`）；只扫当前工作区文本文件，不查 git 历史，已推送历史里的泄露需另用 gitleaks / GitHub secret scanning 兜底。
- 文件类声明只验证存在性与路径，不验证文件内容是否与描述相符；种子数据行数（DATA_COUNT）对照 `sql/data.sql` 的 INSERT 元组，若文档描述运行一段时间后的库规模会把正常增长判成不符；接口数量优先依赖 OpenAPI 规格，没有规格时退化到路由注解，两者都没有只能给存疑。
- 存在已知误报：文档中提到的运行时文件、第三方库内部路径会被判不存在，需要人工裁决。

### 7.2 AI 协作踩坑与后续改进方向

**AI 协作踩坑（真实经历）**

- 让 AI 一次生成大段代码最难的是核对：后来把技术栈、目录、接口前缀、返回约定、判定口径都写进 `AGENTS.md`，并把任务拆成「后端 → 前端 → 联调」小块，每块跑通立刻 commit，返工明显减少。
- AI 写的文档会比代码“超前”：README 声称的 jar 数量、目录树里的目录、脚本文件，与仓库实际常常对不上，抽检才发现，这也正是本工具的出发点。
- 环境坑比业务坑更耗时间：`~/.m2` 不可写要用工程内离线仓库（`-Dmaven.repo.local=lib`）；受限环境 `npm install` 的 esbuild 会 `spawn EPERM`；PowerShell 管道直接喂 UTF-8 的 SQL 会乱码，必须用 `cmd /c "... < schema.sql"`。
- 规则越“聪明”，误报越需要人工兜底：node_modules 里的运行时文件会被当成缺失的文档声明，所以保留人工裁决并追加留痕；旧版 Typora 内置的 Mermaid 6 不支持新语法，图最后统一改成 `graph` + 单行标签才在各端正常显示。

**后续完整版毕设改进方向**

- 引入 OpenAPI 规格解析（paths × methods 与参数），让接口类声明从存疑变为可核验。
- 支持“文档章节 ⇄ 代码目录”的映射，作为证据的补充上下文。
- 把抽取规则做成可配置词表与句式模板，支持英文文档与其他技术栈。
- 增加 CI 模式（命令行或 webhook），在新提交/新版本上自动跑基线与对比；补依赖漏洞 / SBOM / 许可证扫描，向“交付前一致性体检”演进。

---

*本文所述系统与数据均来自本机实际运行结果：真实样本 79 条声明（证实 74 / 证伪 3 / 存疑 2）；自带夹具 37 条（28 / 8 / 1）；样例仓库基线对比 新增 1 / 变化 1。*

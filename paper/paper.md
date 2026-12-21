# 文档声明与代码事实一致性核验系统的设计与实现

## 摘要

AI 辅助编程让“代码和文档一起产出”成为常态，但文档中的功能宣称、数量统计、文件路径和脚本命令并不总是与代码仓库一致。本文设计并实现 ClaimCheck：一个面向本地代码仓库的文档声明核验系统。系统从 Markdown 文档中按 8 类规则抽取可验证声明，为每类声明配置确定性探针（文件清单、依赖清单、SQL 建表语句与 INSERT 种子行数、源码标识、OpenAPI 规格、被核验项目数据库的 COUNT 查询），给出“证实 / 证伪 / 存疑”三态结论与可定位证据，并支持人工裁决与基线对比。以真实项目 README（20 733 字符）为样本的一次核验得到 47 条声明，其中证实 38 条、证伪 8 条、存疑 1 条，发现文档声称的 607 个 jar 实际只有 68 个、6 个 `.bat` 脚本不存在等真实问题。系统前端采用 Vue 3 + Element Plus + ECharts，后端采用纯 Jakarta Servlet 6 + JDBC + Gson，数据库为 MySQL 8/9。

**关键词**：文档一致性；声明核验；确定性探针；证据定位；三态判定；Jakarta Servlet

---

## 1 绪论

### 1.1 背景与问题

在 AI 辅助开发的工作流中，README.md、AGENTS.md 和设计文档通常与代码由同一次生成过程产出。文档描述了“支持哪些功能”“有多少接口”“有几张表”“双击某个脚本即可运行”，但这些声明落笔时并未逐条对照仓库事实。一旦文档落后于代码或被夸大，阅读者（评审者、合作开发者、答辩教师）只能靠人工翻代码逐条核对，成本高且容易遗漏。

2026 年 11 月的一篇预印本研究（arXiv:2611.29916）对 AI 代理上下文文件（AGENTS.md 等）与 README 中的架构声称做了代码一致性核查，发现约 5.3% 的上下文文件声称和 12.2% 的 README 声称在代码中找不到依据。这说明“文档声称与实际实现是否一致”是一个真实且被关注的问题，但目前缺少可直接使用的开源工具。

### 1.2 相关工作与空白

- **密钥泄露扫描**（gitleaks、TruffleHog、detect-secrets）：检查仓库中的凭据泄露，与文档一致性无关。
- **API 契约变更检测**（oasdiff、已归档的 Optic）：比较两份 OpenAPI 规格的破坏性变更，关注“版本之间变了什么”，不核对文档里写的事实。
- **文档格式与链接检查工具**：检查 Markdown 语法、死链，不验证文档内容与代码的一致性。

空白在于：**面向自然语言文档中的数量、文件、脚本、角色、技术栈等可验证声明，自动抽取并给出带证据的三态判定**。本文的工作即针对这一空白。

### 1.3 本文工作

1. 定义了 8 类可验证声明（FILE、JAR_COUNT、TABLE_COUNT、ENDPOINT_COUNT、DATA_COUNT、NPM_SCRIPT、ROLE、TECH）及其抽取规则和跨运行身份键（claim_key）。
2. 为每类声明实现了确定性探针：只读文件系统、只读依赖清单与建表语句、在种子脚本里数 `INSERT INTO` 的元组、只读被核验项目数据库的 `SHOW TABLES` 与 `SELECT COUNT(*)`，不执行被核验项目的代码。
3. 提出“证实 / 证伪 / 存疑”三态判定口径：拿不到确定性证据时输出存疑，不猜测。
4. 实现单页 Web 系统：项目登记、核验报告、证据展示、人工裁决（改文档 / 补代码 / 接受现状 / 确认为真）、基线对比（新增 / 消失 / 结论变化）。
5. 以真实仓库 tnr-system 的 README 为样本完成验证，并构造小样例验证基线对比的正确性。

---

## 2 需求分析

### 2.1 用户与场景

目标用户是需要核对交付文档的开发者或评审者。典型场景：交付前（如实训验收、毕业设计答辩）运行一次核验，查看文档里有哪些声称在仓库中找不到依据或与事实不符；随后修改文档或代码，以第一次核验为基线再次核验，查看修复清单。

### 2.2 功能需求

| 编号 | 需求 | 说明 |
|---|---|---|
| FR1 | 项目登记 | 录入项目名称、本地仓库绝对路径、文档相对路径、可选的数据库连接 |
| FR2 | 声明抽取 | 从文档中抽取 8 类可验证声明，记录文档行号与原文 |
| FR3 | 自动核验 | 对每条声明执行对应探针，输出 verdict（CONFIRMED/REFUTED/UNSURE）、实际值、证据列表 |
| FR4 | 报告展示 | 展示三态统计与声明卡片，支持按结论过滤；证据包含文件路径、行号、原文摘录 |
| FR5 | 人工裁决 | 对每条声明追加裁决（FIX_DOC/FIX_CODE/ACCEPT/CONFIRM）与备注 |
| FR6 | 基线对比 | 可将某次核验设为项目基线；之后每次核验与基线对比，列出新增、消失、结论变化的声明 |
| FR7 | 全局统计 | 项目数、核验次数、声明总数、三态累计与裁决数 |

### 2.3 非功能需求

- **确定性**：探针只做事实查询，不调用大模型，不执行被核验项目的代码。
- **可追溯**：每条结论有证据（file 或 probe 两种类型），file 类型必须给出仓库内相对路径与行号。
- **安全**：核验数据库配置只存本机 MySQL，不写入代码仓库；接口返回项目信息时清空密码字段。
- **易部署**：后端一个 war（依赖只有 3 个 jar），前端静态文件可放在同上下文下，单端口访问。

### 2.4 验收标准

1. 对一个 2 万字级别的真实 README，能在 3 秒内完成抽取与核验并返回报告。
2. 结论与证据可逐条核对（文件存在性、数量、源码行）。
3. 修改文档后的再次核验，基线对比能正确给出新增 / 消失 / 结论变化。
4. 没有 OpenAPI 规格或没有数据库配置时，相关声明判为存疑而不是证伪。

---

## 3 系统设计

### 3.1 总体架构

系统采用前后端分离 + 单 war 部署的两用结构：开发期前端跑 Vite（5173）通过代理访问后端；演示时把 `dist/` 拷进 Tomcat 的 `webapps/claimcheck/`，同上下文访问。

![系统架构](../assets/architecture.svg)

一次核验的主流程：`Verifier.verify(Project)` → 读文档 → `ClaimExtractor.extract` → `RepoContext` 遍历仓库 → `Probes.run` 逐条核验 → 写 `check_run` / `claim` → 汇总计数。

### 3.2 声明模型与抽取规则

`ClaimDraft` 包含五个字段：`ruleId`（规则编号）、`claimKey`（跨运行身份）、`claimText`（原文行，最长 400 字符）、`docLine`（行号）、`expected`（声称值）。

| rule_id | 文档句式示例 | 抽取依据 |
|---|---|---|
| FILE | `reset-db.bat`、`views/cat/List.vue`、`pom.xml` | 文件名/路径正则（限定常见扩展名），跳过 URL 内、`../`、构建输出目录 |
| JAR_COUNT | `607 个 jar` | `(\d+)\s*(个\|份)?\s*jar` |
| TABLE_COUNT | `5 张（数据）表` | `(\d+)\s*张\s*(数据)?表` |
| ENDPOINT_COUNT | `45 个接口` | `(\d+)\s*(个\|条)?\s*(后端)?\s*(API\|接口)` |
| DATA_COUNT | `15 只猫 / 41 条事件 / 6 名志愿者 / 3 个账号` | 数字 + 量词 + 名词 → 映射 cat/event/volunteer/account |
| NPM_SCRIPT | `npm run dev` | `npm run\s+([A-Za-z0-9:_-]+)` |
| ROLE | `ADMIN`、`ZONE_ADMIN`、`VOLUNTEER` | 大写标识词表 + 下划线后缀 `_ADMIN/_USER/_MANAGER/_VOLUNTEER` |
| TECH | `Vue 3`、`Element Plus`、`MySQL`、`Gson` | 18 项技术名词词表 |

抽取值有上限（FILE 25、TECH 14、ROLE 8、NPM_SCRIPT 8，总数 120），同一 `claimKey` 只保留第一次出现。

### 3.3 探针设计

| 规则 | 探针 | 判定 |
|---|---|---|
| FILE | 仓库文件清单匹配（等值或路径后缀，大小写不敏感），跳过 node_modules/target/dist/release 等 | 找到 → CONFIRMED；没有 → REFUTED |
| JAR_COUNT | 统计 `**/lib/**.jar` 数量与字节数 | 数量相等 → CONFIRMED；不等 → REFUTED（actual = 实际个数） |
| TABLE_COUNT | 扫所有 `.sql` 的 `CREATE TABLE`，按表名去重，记录 文件:行号 | 数量相等 → CONFIRMED；不等 → REFUTED |
| ENDPOINT_COUNT | 只认 OpenAPI/Swagger 规格文件（JSON 里数 HTTP 方法键；YAML 里数方法行） | 无规格 → UNSURE；有规格则比较数量 |
| DATA_COUNT | 先在仓库 `.sql` 里数 `INSERT INTO <表>` 的元组（种子脚本）；没有种子脚本时才用项目配置连 MySQL：`SHOW TABLES` 找候选表，`SELECT COUNT(*)` | 种子行数或在线行数相等 → CONFIRMED；不等 → REFUTED；两种数据源都取不到 → UNSURE。有种子时另附在线库 COUNT 作参考 |
| NPM_SCRIPT | 全部 `package.json` 的 `scripts` 中按脚本名查找 | 找到 → CONFIRMED（actual=实际命令）；package.json 存在但无此脚本 → REFUTED |
| ROLE | 在代码文件（.java/.ts/.js/.vue/.sql/.py/.xml/.properties/.kt，排除 md）里按独立词、大小写敏感搜索 | 找到 → CONFIRMED（附 文件:行号）；找不到 → REFUTED |
| TECH | 前端查 `package.json` 的 dependencies/devDependencies，后端查 `pom.xml` 文本，Python 查 requirements/pyproject，Docker 查 Dockerfile | 命中 → CONFIRMED（版本或文件行号）；有清单但无该依赖 → REFUTED；无清单 → UNSURE |

`RepoContext` 一次遍历仓库生成文件清单（最多 40 000 个文件），所有探针共用；读取文件上限 4 MB。

### 3.4 三态判定与证据模型

| verdict | 含义 |
|---|---|
| CONFIRMED | 探针取得与声明一致的事实 |
| REFUTED | 探针取得与声明矛盾的事实 |
| UNSURE | 缺少可判定的事实来源（无 OpenAPI 规格、未配数据库、连接失败、探针异常、词表外技术名） |

证据为 JSON 数组，元素 `{kind: "file"|"probe", path?, line?, excerpt?, detail?}`，存入 `claim.evidence_json`，接口返回时反序列化为列表。

### 3.5 跨运行身份与基线对比

`claimKey` 设计：FILE → `FILE:<小写文件名>`；数量类 → 规则名本身（如 `TABLE_COUNT`）；DATA_COUNT → `DATA_COUNT:<noun>`；NPM_SCRIPT → `NPM_SCRIPT:<脚本名>`；ROLE → `ROLE:<标识>`；TECH → `TECH:<字典键>`。

对比算法：以本次声明与基线声明按 `claimKey` 建映射；本次有基线无 → 新增；基线有本次无 → 消失；键相同但 verdict / expected / actual 有差异 → 结论变化（并给出 from/to 两组值）。

### 3.6 数据库设计

库 `claimcheck`，4 张表，外键级联删除：

| 表 | 主要字段 |
|---|---|
| project | project_id PK、name、repo_path、doc_path、db_url、db_user、db_password、baseline_run_id、created_at、updated_at |
| check_run | run_id PK、project_id FK、doc_path、doc_sha256、doc_chars、total、confirmed、refuted、unsure、duration_ms、created_at |
| claim | claim_id PK、run_id FK、claim_key、rule_id、claim_text、doc_line、expected、actual、verdict、evidence_json、created_at |
| adjudication | adj_id PK、claim_id FK、decision、note、created_at |

索引：`check_run(project_id)`、`claim(run_id)`、`claim(claim_key)`、`adjudication(claim_id)`。

---

## 4 系统实现

### 4.1 后端

后端为 Maven war 工程（Java 17、`finalName=claimcheck`），`pom.xml` 依赖仅 `jakarta.servlet-api 6.0.0 (provided)`、`mysql-connector-j 8.3.0`、`gson 2.13.2`。Servlet 用 `@WebServlet` 注解注册（无 web.xml），CORS 与编码由 `@WebFilter("/*") CorsFilter` 处理；统一响应 `Result{code,msg,data}`，异常经 `BizException` 映射为业务码。

核心类：

- `ClaimExtractor`：按行正则抽取 8 类声明（上限控制与去重）。
- `Probes`：8 种探针，返回 `ProbeResult{verdict, actual, evidence[]}`。
- `Verifier`：读文档（UTF-8，计算 SHA-256）→ 抽取 → 循环探针 → 写库 → 回填汇总。
- `ClaimDao`：批量写入、按 run 查声明并附裁决（一次查询按 claim_id 分组）。

### 4.2 前端

Vue 3 + Vite + Element Plus + ECharts + Axios，hash 路由（`/projects`、`/runs/:id`）。`Projects.vue` 负责项目登记与运行；`RunReport.vue` 负责统计卡片、环形图、过滤、声明卡片、证据、裁决弹窗与基线对比。`request.ts` 的拦截器把 `{code,msg,data}` 拆成 `data` 或抛出 `msg`；`resolveBaseURL()` 在开发期用 `/api`（Vite 代理），生产期按当前页面路径拼 `api`，因此部署在 `/claimcheck/` 上下文下亦可工作。

### 4.3 关键代码（节选）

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

---

## 5 系统测试与验证

### 5.1 测试环境

Windows 11、JDK 21、Tomcat 11.0.22、MySQL 9.4、Maven 3.9.16、Node 25.2。后端以 `mvn clean package` 构建为 `claimcheck.war` 部署于 `/claimcheck` 上下文；前端 `vite build` 后拷入 webapp 根，浏览器访问 `http://localhost:8080/claimcheck/`。

### 5.2 真实样本：tnr-system 的 README.md

样本为本地另一个真实项目 `tnr-system` 的 `README.md`（20 733 字符，441 行）。核验结果：

| 指标 | 值 |
|---|---|
| 声明总数 | 47 |
| 证实 | 38 |
| 证伪 | 8 |
| 存疑 | 1 |
| 用时 | 919 ms |

证伪条目中发现的实际不一致：

1. **jar 数量**：文档写 `607 个 jar`，探针在 `lib` 目录数到 **68 个**（约 21 MB）。
2. **6 个脚本文件不存在**：`reset-db.bat`、`build-all.bat`、`start-backend.bat`、`start.bat`、`build.bat`、`start-frontend.bat` 均被 README 目录树罗列，但仓库根目录里一个都没有。
3. 另有一条 `client.mjs` 被抽取为文件声明，实为 `node_modules` 内 vite 文件，探针按项目文件判为不存在——属于已知误报，可用裁决「接受现状」处理。

需要说明的是 DATA_COUNT：文档写 `灌完后：15 只猫 / 41 条事件 / 6 名志愿者 / 3 个账号`，这是对种子数据规模的陈述。探针据此去数 `sql/data.sql` 的 `INSERT INTO` 元组（cat 15、event 41、volunteer 6）和 `schema.sql` 的 `sys_user`（3），四条全部证实；同时在证据里附上在线库 `SELECT COUNT(*)` 的结果（19 / 39 / 10 / 7），并注明“可能已被后续操作修改，仅作参考”。这个数据源的选择是必要的：早期版本直接对在线库做 COUNT，把用户后来改过的库当成文档错误，属于误判。

存疑 1 条：`45 个接口` —— 仓库没有 OpenAPI/Swagger 规格，接口清单是自然语言表格，探针拒绝猜测。

证实条目包括：`TABLE_COUNT=5`（`sql/schema.sql` 第 17/32/54/76/89 行的 5 条 `CREATE TABLE`）、`ROLE:ADMIN/ZONE_ADMIN/VOLUNTEER`（`backend/.../Perm.java:8-10`）、`TECH:vue/element-plus/echarts/pinia/vite/mysql/maven/gson/servlet/tomcat`、`NPM_SCRIPT:dev/build`、以及 `pom.xml`、`web.xml`、`db.properties`、`schema.sql`、`dev-server.mjs` 等文件。

### 5.3 基线对比测试

构造小样例仓库（`sql/schema.sql` 两张表、`package.json`、`README.md` 7 条声明）。第一次核验为基线（run 4），随后把 README 中“3 个接口”改为“4 个接口”并新增一个文件引用，再核验（run 5）。`GET /api/runs/5/compare` 返回：

- `added`：1 条（新增的文件声明）
- `changed`：1 条（`ENDPOINT_COUNT` 的 expected 从 3 → 4，verdict 仍为 UNSURE）
- `removed`：0 条

验证了 baseline 对齐算法（按 `claimKey`）的正确性。

### 5.4 边界与人工裁决

- 数据源边界：有种子脚本时 DATA_COUNT 按 `INSERT` 元组判定（在线库只作参考证据）；无种子脚本且未配数据库时返回 UNSURE。
- 无 package.json 时 NPM_SCRIPT 与前端 TECH 判 UNSURE；有 package.json 但在 scripts/依赖中缺失时判 REFUTED。
- 人工裁决接口 `POST /api/claims/{id}/adjudicate` 追加记录；报告页每条声明可多次裁决并全部展示。
- 重复运行同一文档：除耗时外，三态分布完全一致（47/38/8/1），验证探针的确定性。

### 5.5 性能

一次核验（47 条声明，含 4 次种子脚本计数与 4 次在线库 COUNT 查询）耗时约 0.9 秒；`RepoContext` 一次遍历即可被所有探针复用，`tnr-system` 仓库（排除 node_modules/target 后）遍历约 0.1 秒。前端报告页首屏渲染 < 1 秒。

---

## 6 部署与使用

### 6.1 部署步骤

1. `cmd /c "mysql -uroot -p*** --default-character-set=utf8mb4 < sql\schema.sql"` 建库。
2. 复制 `backend/src/main/resources/db.properties.example` 为 `db.properties` 并填写连接（或设置环境变量 `CLAIMCHECK_DB_URL/_USER/_PASSWORD`）。
3. `cd backend && mvn clean package` → `target/claimcheck.war`。
4. 将 war 放入 `%CATALINA_HOME%\webapps\`，启动 Tomcat 11；访问 `/claimcheck/api/ping` 确认。
5. `cd frontend && npm install && npm run build`，把 `dist/*` 拷进 `webapps/claimcheck/`，访问 `http://localhost:8080/claimcheck/`。

### 6.2 使用与演示

项目页新建项目（仓库路径 + 文档路径，可选数据库）→ 点「运行核验」→ 报告页查看三态统计与声明卡片 → 点「证伪」过滤 → 打开任意一条看证据（文件路径:行号）→ 点「裁决」记一条处理意见 → 回页头点「设为基线」→ 修改文档后再点「重新核验」，顶部出现基线对比（新增 / 消失 / 结论变化）。

两分钟演示脚本见 `docs/demo-script.md`。

---

## 7 总结与展望

### 7.1 已完成的工作

本文围绕“文档声称与代码事实是否一致”这一问题，完成了从声明分类、规则抽取、确定性探针、三态判定、证据模型到基线对比与人工裁决的闭环系统，并在真实项目 README 上验证出 8 条确实存在的不一致。系统只使用 Servlet、JDBC、Gson 与原生 SQL，全部逻辑透明、可逐行讲解。

### 7.2 局限

- 只覆盖 8 类可机检的声明；描述性、功能性的文字（如“支持三角色权限”中的“权限”语义）不在覆盖范围。
- 文件类声明只验证存在性与路径，不验证文件内容是否与描述相符。
- 种子数据行数（DATA_COUNT）对照的是 `sql/data.sql` 的 INSERT 元组；若文档描述的是运行一段时间后的库规模，该口径会把正常增长判成不符。在线库行数在证据里只作参考。
- 接口数量依赖 OpenAPI 规格，没有规格的项目只能给存疑。
- 存在已知误报：文档中提到的运行时文件、第三方库内部路径会被判不存在，需要人工裁决。

### 7.3 后续方向

- 引入 OpenAPI 规格解析（paths × methods 与参数），让接口类声明从存疑变为可核验。
- 支持“文档章节 ⇄ 代码目录”的映射，作为证据的补充上下文。
- 把抽取规则做成可配置词表与句式模板，支持英文文档与其他技术栈。
- 增加 CI 模式（命令行或 webhook），在新提交/新版本上自动跑基线与对比。

---

*本文所述系统与数据均来自本机实际运行结果：样本核验 47 条声明（证实 38 / 证伪 8 / 存疑 1，919 ms）；样例仓库基线对比 新增 1 / 变化 1。*

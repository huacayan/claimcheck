# ClaimCheck — 项目约定（给 AI 与协作者）

> 文档声明与代码事实一致性核验系统。Vue 3 + Element Plus + ECharts ／ Jakarta Servlet 6 + JDBC + Gson ／ MySQL 8/9。

## 目录速览

```
backend/
  src/main/java/com/claimcheck/
    common/    Result / BizException / JsonUtil / DbUtil / WebUtil（统一响应、读 body、拆 pathInfo）/ FolderPicker（进程内调 Windows 文件夹选择框）
    filter/    CorsFilter.java
    model/     Project / CheckRun / Claim / Adjudication
    dao/       ProjectDao / RunDao / ClaimDao
    analyze/   ClaimExtractor（抽声明 + TREE/CONFLICT/GITIGNORE） Probes（8 类探针 + TREE/CONFLICT/GITIGNORE） RepoContext（仓库文件遍历） Verifier（一次核验）
    servlet/   Ping / Project / Run / Claim / Stats / Fs（@WebServlet 注解路由，无 web.xml）
  src/main/resources/  db.properties.example（真实 db.properties 不入库）
                       rules/vocab.json（技术名词 / 数量名词 / 角色词 / 外部脚本 词表，改配置即生效）
                       secret/gitleaks.toml（gitleaks 默认密钥规则表）
  src/test/java/       JUnit 5（61 个用例）：NumSpec / ClaimExtractor / Probes / DemoRepoSampleTest
frontend/
  src/api/     request.ts（axios 拦截器，返回 data 字段） index.ts（全部接口）
  src/views/   Projects.vue（项目列表 + 新建/编辑弹窗） RunReport.vue（报告 + 基线对比 + 筛选/搜索/导出 + 裁决）
  src/router/   hash 路由：/projects、/runs/:id
sql/schema.sql    建库脚本（4 张表，含外键级联）
sql/demo-data.sql 演示项目种子
samples/demo-repo 自带最小演示仓库（故意写错；不参与自检扫描）
release/          成品包：claimcheck.war + dist + sql（免构建直接跑）
docs/             需求、设计、架构、规则、演示脚本、openapi.yaml
paper/paper.md    简化版论文（7 章）
assets/           架构图（相对路径引用，不裂图）
.github/workflows/ci.yml  CI：mvn test / package + npm build
```

## 设计摘要（docs/design.md，写代码前先对这里）

- **数据库 `claimcheck`（4 张表，见 `sql/schema.sql`）**
  - `project`：`project_id`、`name`、`repo_path`、`doc_path`、`db_url / db_user / db_password`、`baseline_run_id`
  - `check_run`：`run_id`、`project_id`、`doc_sha256`、`total / confirmed / refuted / unsure`、`duration_ms`
  - `claim`：`claim_id`、`run_id`、`claim_key`、`rule_id`、`claim_text`、`doc_line`、`expected`、`actual`、`verdict`、`evidence_json`
  - `adjudication`：`adj_id`、`claim_id`、`decision`、`note`
  - 级联：`project → check_run → claim → adjudication`；`baseline_run_id` 是逻辑引用（不建外键）。
- **API 路径前缀**：Servlet 标注 `/api/*`，实际 `/claimcheck/api/...`（上下文 `/claimcheck`）。路由：`/api/ping`、`/api/stats/overview`、`/api/projects...`、`/api/runs...`、`/api/claims/{id}/adjudicate`、`/api/fs/pick|inspect|dirs`。
- **数据返回约定**：统一 `{code, msg, data}`；`code=0` 成功，非 0 报错（400 / 404 / 500）。列表直接是数组；报告详情 `{run, claims}`；对比 `{runId, baselineRunId, added[], removed[], changed[], status ∈ OK|NO_BASELINE|SELF}`；项目对象的 `dbPassword` 恒为 null，用 `hasDb` 表示配没配库。
- 前端只通过 `api/index.ts` 调接口；`request.ts` 拦截器已把 `data` 解出来，页面不判 `code`。

## 常用命令

```bash
# 建库（必须用 cmd 重定向，PowerShell 管道喂 UTF-8 中文会报 1064）
cmd /c "mysql -uroot -p**** --default-character-set=utf8mb4 < sql\schema.sql"

# 后端打包（本机受限环境用工程内离线仓库；正常环境去掉 -Dmaven.repo.local=lib）
cd backend && mvn -Dmaven.repo.local=lib clean package      # → target/claimcheck.war

# 单元测试（61 个用例，不连库不启 Tomcat）
cd backend && mvn -Dmaven.repo.local=lib test

# 前端
cd frontend && npm install --ignore-scripts                 # 受限环境 esbuild postinstall 会 EPERM
npm run build                                               # → dist/（base './'，hash 路由，单端口可部署）
npm run dev                                                 # http://localhost:5173，代理 /api → 8080/claimcheck

# 一键启动/停止（Windows，纯 ASCII 批处理，详见 README）
preflight.bat    # 双击：JDK/Tomcat/war/dist/db.properties/MySQL 端口/探活 逐项自检
start.bat        # 双击：探测已在跑就开浏览器，否则建 .run-claimcheck 并启动 Tomcat（war 缺失时自动用 release/claimcheck.war）
stop.bat         # 停止 Tomcat
```

部署到 Tomcat 11（`jakarta.servlet 6`）：把目标 war 放进 webapps 即可，上下文 `/claimcheck`。
单端口模式（推荐演示）：解压后的 `webapps/claimcheck/` 里把 `dist/*` 拷进去，访问 `http://localhost:8080/claimcheck/`。
开发/受限环境若 `vite`/`esbuild` 报 `spawn EPERM`，需要放行子进程（审批）或直接部署 dist。

## 核心口径（改动前务必看）

- **三态结论**：`CONFIRMED` 证实 / `REFUTED` 证伪 / `UNSURE` 存疑。拿得到确定性证据才下前两者；探针跑不了、没有数据源（如没有 OpenAPI 规格、没配数据库）一律 `UNSURE`，不允许猜。
- **claim_key 是跨运行比对的键**：FILE 用文件名小写；数量类用规则名（同一规则只有一条，值变→compare 里显示「变化」）；DATA_COUNT 用 `DATA_COUNT:<noun>`；NPM_SCRIPT 用脚本名；ROLE / TECH 用标识名。改 key 会让基线对比把同一件事拆成「消失 + 新增」。
- **抽取只做 8 类（ClaimExtractor）**：FILE / JAR_COUNT / TABLE_COUNT / ENDPOINT_COUNT / DATA_COUNT / NPM_SCRIPT / ROLE / TECH + 3 项专项检查：`TREE`（目录树代码块 ├──/└── 缩进还原完整相对路径）、`CONFLICT`（同 key 两处声称值区间不相交，判存疑）、`GITIGNORE`（x 已被 .gitignore 忽略 / 密钥不入库）；另有一项**内置检查** `SECRET_SCAN`（不靠文档声明，每次核验都跑）。宁可漏抽，不可乱抽；每类必须有确定性探针。
- **数量与版本口径**：数量类支持阿拉伯/中文数字（二~九十九，单独“一”不抽）、约数（±20%）、区间、≥/≤，规范成 `NumSpec` 文本（`607`、`约 20`、`5~6`、`≥ 20`、`≤ 20`）；`JAR_COUNT` 同句带体积时写成 `607 / 23MB` 并容差 10%；`TECH` 带主版本（`vue 3`、`servlet 6`、`mysql 8`）时与依赖实际主版本比对，不等判证伪。
- **引用与豁免不算声明**：引号（「」『』“”）内是引用/举例不抽；`<!-- claimcheck:ignore-start/end -->` 之间、带 `claimcheck:ignore-line` 的行不抽；`.gitignore` 忽略的文件找不到判 `UNSURE`（本地/生成文件本就不入库）。
- **探针必须是确定性的**（Probes）：文件遍历只读、跳过 node_modules/target/dist/samples 等；不执行被核验项目的代码；数据库只执行 `SHOW TABLES` 与 `SELECT COUNT(*)`。
- **接口数口径**：先看 `docs/openapi.yaml` 类规格；没有规格时只数路由级注解（`@GetMapping/@PostMapping/@RequestMapping`，支持数组/常量）；`@WebServlet` 与 web.xml `url-pattern` 是 servlet 级，不当接口数（只写进存疑证据）。本仓库自己的「19 个接口」靠 `docs/openapi.yaml` 证实。
- **词表可配置**：`ClaimExtractor` 用的 TECH 正则、DATA_COUNT 名词、roleHints/roleStop/roleSuffixes、externalFiles、ignoreExts 都在 `resources/rules/vocab.json`（`RuleVocab` 加载）；新增词条改 JSON，不改 Java。导出接口 `GET /api/runs/{id}/export?format=json|html` 走 `ReportExporter`，返回文件而非 `{code,msg,data}`。
- **TREE 缩进栈**：父节点按「最近一个缩进更小的条目」定，不限 4 列；`CONFLICT` 不把「有 N 条…」这类实例描述当总量声明。
- **GITIGNORE 口径**：只比对 `.gitignore` 规则（`!` 反选、顺序生效；裸文件名会按后缀/最后一段匹配），不读文件内容、不做密钥内容扫描；`GITIGNORE:secrets` 只按文件名（`.env` / `id_rsa` / `*.pem` / `*.key` / `.npmrc` 等）判，`.example` / `.sample` / `.template` 不算。
- **SECRET_SCAN 口径**（`analyze/SecretScanner` + `analyze/GitleaksConfig`）：规则表 = gitleaks 默认配置（`src/main/resources/secret/gitleaks.toml`，222 条）+ 自补的 `generic-sk-key`（DeepSeek 等 `sk-` 开头 key）；判定顺序照 gitleaks：正则命中 → 取密钥（secretGroup 或第一个非空捕获组）→ 熵阈值 → `gitleaks:allow` 行内豁免 → 全局/规则 allowlist（regexes/paths/stopwords，regexTarget=secret|match|line，condition=or|and）；只扫当前工作区文本（跳 `release/`、`dist`、压缩产物、锁文件、`.example`），不查 git 历史；命中片段只留前 4 后 4；`Verifier` 固定写一条 `SECRET_SCAN:repo`（`docLine=null`）。
- **不把被核验仓库的密钥写进仓库**：`db.properties` 已 gitignore；项目表的 `db_password` 接口返回时置空，编辑时留空表示沿用旧密码。
- **证据必须可点**：每条证据是 `{kind: file|probe, path?, line?, excerpt?, detail?}`，`file` 类型要能定位到仓库内相对路径（带行号）。
- **文档里的声明原文不要改**：`doc_line` 是文档原始行号（1 开始），claim_text 截断到 400 字符。
- **多文档核验**：`project.doc_path` 可以写多份（逗号/顿号/分号/换行分隔，`Verifier.parseDocs`）；多文档时 claim_key 前缀文档路径（`docs/design.md#TABLE_COUNT`），单文档时保持原 key 不变；`check_run.doc_path` 存实际核验的文档列表。

## 已知坑

- Windows PowerShell 5.1 用管道喂 UTF-8 SQL 会乱码，建库用 `cmd /c "... < schema.sql"` 或 `--default-character-set=utf8mb4`。
- 本机受限环境里 `~/.m2` 不可写：用 `-Dmaven.repo.local=lib`（lib 目录为离线仓库，已 gitignore）；`npm install` 要加 `--ignore-scripts`；`npm run build` 需要放行 esbuild 子进程。
- 前端生产环境 API 前缀按当前页面目录拼（`resolveBaseURL()`），部署上下文变 `/claimcheck/` 也能用；开发期走 Vite 代理。
- 不要把 `README` 里声称的命令写死在代码里；演示文案要跟 `paper/paper.md` 的数字一致（真实样本 79 条 / 74 证实 / 3 证伪 / 2 存疑；自带样例 37 / 28 / 8 / 1；自检 71 条 / 70 证实 / 0 证伪 / 1 存疑）。
- 修改 `ClaimExtractor` 或 `Probes` 后先跑 `mvn test`：`DemoRepoSampleTest` 把 `samples/demo-repo` 的三态分布（37/28/8/1）钉死；真实项目回归可 `POST /api/projects/1/run`。
- `samples/` 目录名在 RepoContext 的跳过名单里（自带的演示仓库不算项目自身代码/建表脚本）；往里放东西不会改变自检的 TABLE_COUNT。
- `DATA_COUNT` 的口径：先数仓库 `.sql` 的 `INSERT INTO` 元组（“灌完后 N 条”说的是种子脚本），在线库 `COUNT(*)` 只作参考证据；不要把在线库当主判定源，用户会改库。
- 「选择文件夹…」的主路径是后端 `POST /api/fs/pick`：在 JVM 进程内用 JNA 直接调 Windows Shell 的 `IFileOpenDialog`（`FOS_PICKFOLDERS`）弹 Windows 10/11 新版资源管理器样式文件夹选择框（面包屑、搜索、左侧导航），代码在 `common/FolderPicker.java`，**不启动子进程**；失败/非 Windows 时前端自动退回 `GET /api/fs/dirs` 的网页内目录浏览。旧版用 `powershell.exe` 内联 C# 的做法已废弃：Tomcat 的 JVM 在某些环境（如 Agent 沙箱）里无法创建 powershell 子进程（CreateProcess error=5），弹不出框。

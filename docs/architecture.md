# 系统架构

```
┌──────────────── 浏览器（Vue 3 + Element Plus + ECharts）────────────────┐
│ Projects.vue   项目列表：新建/编辑/删除、运行核验、最近报告入口            │
│ RunReport.vue  报告页：三态统计 + 环形图、基线对比、声明卡片与证据、人工裁决 │
└───────────────────────────────┬────────────────────────────────────────┘
                                │ /api/*（Vite 代理 / 同上下文相对路径）
┌───────────────────────────────▼────────────────────────────────────────┐
│                    Tomcat 10/11 · Jakarta Servlet 6                     │
│  CorsFilter → PingServlet / ProjectServlet / RunServlet / ClaimServlet /  │
│               StatsServlet / FsServlet                                  │
│                                                                          │
│  Verifier.verify(project)                                 ••• 一次核验 ••• │
│    1. 读文档 → SHA-256、字符数                                            │
│    2. ClaimExtractor.extract(text) → 8 类声明 + TREE/CONFLICT/GITIGNORE（ClaimDraft）  │
│    3. RepoContext.files() 一次遍历（跳过 node_modules/target/dist/samples…）│
│    4. Probes.run(ctx, project, draft) → 三态结论 + 证据                    │
│    5. 落库 check_run + claim → 汇总 total/confirmed/refuted/unsure        │
└──────────┬───────────────────────────┬─────────────────────────────────┘
           │                           │
   ┌───────▼────────┐          ┌───────▼──────────────┐
   │ 被核验仓库(只读) │          │ 被核验项目 MySQL(只读) │
   │ 文件清单/文本    │          │ SHOW TABLES / COUNT(*)│
   └────────────────┘          └──────────────────────┘
           │
   ┌───────▼──────────────────────────────────────────────────────────────┐
   │ ClaimCheck MySQL（库 claimcheck）：                                    │
   │ project（含 baseline_run_id）→ check_run → claim → adjudication        │
   └───────────────────────────────────────────────────────────────────────┘
```

## 一次核验的时序

1. `POST /api/projects/{id}/run`
2. `Verifier` 读 `docPath`（默认 `README.md`）→ 写 `check_run`（doc_sha256、doc_chars）
3. `ClaimExtractor` 按 8 类句式从文档中抽声明（每条：ruleId / claimKey / docLine / expected），另抽 TREE（目录树代码块）、CONFLICT（同 key 两处声明不一致）、GITIGNORE（x 已被 .gitignore 忽略 / 密钥不入库）三项专项
4. 对每条声明调用对应探针：
   - 文件系统探针（FILE、JAR_COUNT、TABLE_COUNT、NPM_SCRIPT、ROLE、TECH）
   - 接口契约探针（ENDPOINT_COUNT：优先 OpenAPI/Swagger 规格；没有则只数路由级注解，@WebServlet/web.xml 不算）
   - 数据探针（DATA_COUNT：优先数仓库 `.sql` 的 `INSERT INTO` 种子元组数，没有种子脚本才连被核验项目自己的库 `SELECT COUNT(*)`）
5. `claim` 表逐条写入 verdict / actual / evidence_json，回填 `check_run` 四个计数
6. 前端 `GET /api/runs/{id}` 拉报告；`GET /api/runs/{id}/compare` 与项目基线对比

## 基线对比

- `project.baseline_run_id` 指向某次 `check_run`。
- 两次运行用 `claim_key` 对齐：
  - 本次有、基线没有 → **新增**
  - 基线有、本次没有 → **消失**
  - 键相同但 verdict / expected / actual 有变 → **结论变化**
- 比对只读历史数据，不改写任何旧记录。

## 数据库（4 张表，`sql/schema.sql`）

| 表 | 作用 | 关键列 |
|---|---|---|
| `project` | 核验项目（本地仓库 + 文档 + 可选 DB 连接） | `repo_path`、`doc_path`、`db_url/db_user/db_password`、`baseline_run_id` |
| `check_run` | 一次核验运行 | `doc_sha256`、`total/confirmed/refuted/unsure`、`duration_ms` |
| `claim` | 一条声明及结论 | `claim_key`、`rule_id`、`doc_line`、`expected`、`actual`、`verdict`、`evidence_json` |
| `adjudication` | 人工裁决记录 | `claim_id`、`decision`、`note`、`created_at` |

外键：`check_run.project_id → project`（级联删）、`claim.run_id → check_run`（级联删）、
`adjudication.claim_id → claim`（级联删）。删项目即清空它的全部运行与裁决。

## 为什么是 Servlet 而不是框架

整个后端只有 27 个 Java 文件（6 个 Servlet、3 个 DAO、1 个过滤器、一组分析类与工具类），
依赖只有 `jakarta.servlet-api`、`mysql-connector-j`、`gson`、`jna` 四个（`jna` 只用于在进程内调 Windows 的文件夹选择框）。
没有隐藏的魔法：路由是 `@WebServlet` 注解，JSON 是 Gson，SQL 是 PreparedStatement，
答辩时任何一行都能讲清楚。

## 验证与回归

- 单元测试：`backend/src/test` 50 个 JUnit 5 用例（`NumSpecTest` / `ClaimExtractorTest` / `ProbesTest` / `DemoRepoSampleTest`），`mvn test` 即可，不连库不启 Tomcat。
- 回归夹具：`samples/demo-repo`（故意写错的小仓库）→ 37 条声明，证实 28 / 证伪 8 / 存疑 1，由 `DemoRepoSampleTest` 钉住。
- CI：`.github/workflows/ci.yml`（`mvn test` → `mvn package`；`npm ci` → `npm run build`，上传 war 与 dist 产物）。
- 部署自检：`preflight.bat` 逐项检查 JDK/Tomcat/war/dist/db.properties/MySQL 端口/探活；`release/` 放了成品 war 与 dist，`start.bat` 会自动选用。

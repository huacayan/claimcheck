# Day 5 · 前后端联调自查记录（2026-12-24）

> 注：这份记录写于当天。后来接口新增了 `/runs/{id}/export` 与撤销裁决的 `DELETE /claims/{claimId}/adjudications/{adjId}`（共 19 个），规则与数字也随之后迭代变化，现状以 README 为准。

> 对应手册 Day 5–6「AI-Native MVP 编码实现与联调」：后端 + 前端 + 4 项必测自查。
> 本项目 D5 前已完成后端 / 前端 / 联调（见下方提交记录），这一天的动作是把 4 项必测逐条跑一遍并留痕。

## 1. 后端与数据库

| 项 | 落地 | 位置 |
|---|---|---|
| 建表 | `sql/schema.sql`：4 张表（project / check_run / claim / adjudication），外键级联；`cmd /c "mysql ... < sql\schema.sql"` 建库 | `sql/` |
| 核心 API | 17 个接口（项目 CRUD、运行核验、报告详情、基线对比/设基线、人工裁决、文件识别）；`@WebServlet` 注解路由 | `backend/src/main/java/com/claimcheck/servlet/` |
| 参数校验 / 错误提示 | 统一 `{code, msg, data}`：缺必填 → `400 请填写项目名称`；仓库不存在 → `400 仓库路径不存在：…`；没有 Markdown 文档 → `400 仓库里没有可核验的 Markdown 文档…`；不存在 → `404 …` | `ProjectServlet.handle` / `BizException` |
| CORS | `@WebFilter("/*") CorsFilter`，预检返回 204 | `filter/CorsFilter.java` |

## 2. 前端

`frontend/src/views/Projects.vue`（登记 / 自动识别回填 / 运行核验 / 历史）与 `RunReport.vue`（三态统计 + 环形图、覆盖度条、筛选、声明卡片与证据、裁决、基线对比、导出修复清单），数据全部走 `/claimcheck/api`，无写死假数据。

## 3. 4 项必测自查（实测时间 2026-12-24 09:06–09:07）

| 测试 | 做法 | 结果 |
|---|---|---|
| ① 持久化 | 新建项目 `d5-check` → 改名 → 运行核验（36 条）→ 设为基线 #61 → **杀掉 Tomcat 重启** → `GET /api/projects/12` | 通过：`name=d5-check-renamed`、`baselineRunId=61`、`lastRun.total=36`；`GET /api/runs/61` 仍有 36 条 claims、`isBaseline=true` |
| ② 状态变更 | `PUT /api/projects/12` 改名后列表立刻变；设基线后基线字段变化；随后 `DELETE` 级联清掉 | 通过 |
| ③ 异常提示 | 缺 `name` 提交 → `{"code":400,"msg":"请填写项目名称"}`；仓库无 md → 400 提示；坏 JSON → 500 且 `msg` 可读（不是白屏） | 通过 |
| ④ 控制台 / 网络 | 首页 `200`、静态资源 `index-*.js` `200`、`/api/stats/overview` `200`、`/api/ping` `200`；`OPTIONS` 预检 `204` + `Access-Control-Allow-Origin: *` | 通过 |

复现命令（PowerShell 5.1 下 JSON 用文件传，避免引号被吞）：

```powershell
$b = "http://localhost:8080/claimcheck/api"
curl.exe -s -X POST -H "Content-Type: application/json" --data-binary "@new.json" "$b/projects"
curl.exe -s -X POST "$b/projects/12/run"
curl.exe -s "$b/projects/12"
```

## 4. 小步提交记录（节选）

```
b2c35d9 feat(analyze): 新增 GITIGNORE 规则（声明式安全检查）
6e72b69 feat(verify): 没 README 时自动换候选文档；整个仓库没有 md 时给明确提示
3203108 feat: 升级检测规则与交付质量（JUnit 37 用例 + CI + release 成品包 + preflight 自检）
5099478 docs(paper): D4 论文前四章按手册重写
781aff4 docs: 完成 D3 系统设计文档（docs/design.md）
47485ee fix(analyze): 引号/豁免区不算声明，.gitignore 文件找不到判存疑
ea730c9 docs: add docs/requirements.md (D2)
14116c7 chore: 初始化 ClaimCheck 仓库骨架、建库脚本与 .env.example
```

## 5. 遗留

- 没有需要修的报错：4 项必测全部通过，未改业务代码。
- 演示前建议先双击 `preflight.bat`（JDK / Tomcat / war / dist / db.properties / MySQL 端口 / 探活）。

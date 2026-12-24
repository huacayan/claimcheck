# 规则与判定口径

## 8 类可验证声明

| rule_id | 文档里长什么样 | 探针怎么查 | 判定 |
|---|---|---|---|
| `FILE` | `reset-db.bat`、`pom.xml`、`views/cat/List.vue` | 遍历仓库文件清单（跳过 `node_modules`、`target`、`dist`、`.git`、`samples` 等），按文件名或路径后缀匹配 | 找到即证实；找不到即证伪；`startup.bat` 等外部工具文件名不抽取 |
| `JAR_COUNT` | `607 个 jar` | 数仓库里 `**/lib/**.jar` 的数量与总大小 | 数量相等即证实；不等即证伪，actual 写实际数量与 MB |
| `TABLE_COUNT` | `5 张（数据）表` | 扫所有 `.sql` 的 `CREATE TABLE`，按表名去重 | 数量相等即证实；不等即证伪，证据给出每张表的 `文件:行号` |
| `ENDPOINT_COUNT` | `45 个接口` | 优先数 OpenAPI/Swagger 规格（JSON 里数 HTTP 方法键；YAML 里数方法行）；没有规格时只数**路由级**注解（`@GetMapping/@PostMapping/@RequestMapping` 的路径，支持数组与常量引用）；`@WebServlet` 与 web.xml 的 `url-pattern` 是 servlet 级，不当接口数，只在存疑证据里写出来 | 有规格/注解就比数量；两者都没有一律存疑（自然语言接口表格不算契约） |
| `DATA_COUNT` | `15 只猫 / 41 条事件 / 6 名志愿者 / 3 个账号` | 先在仓库 `.sql` 里数 `INSERT INTO <表>` 的元组（种子脚本，应对照“灌完后 N 条”这类说法）；没有种子脚本时才用项目配置的 MySQL，`SHOW TABLES` 找候选表，`SELECT COUNT(*)` | 种子行数或在线行数相等即证实；不等即证伪；两种数据源都取不到 → 存疑。有种子时另附在线库 COUNT 作参考证据 |
| `NPM_SCRIPT` | `npm run dev` | 读 `package.json` 的 `scripts` | 存在即证实并附实际命令；有 package.json 但没这个脚本即证伪；没有 package.json → 存疑 |
| `ROLE` | `ADMIN`、`ZONE_ADMIN`、`VOLUNTEER` | 在源码（.java/.ts/.vue/.sql/...，跳过 md 与 docs）里找大小写敏感的独立词 | 任意一处出现即证实（附 `文件:行号`）；找不到即证伪 |
| `TECH` | `Vue 3`、`Element Plus`、`MySQL`、`Gson`、`Tomcat 11`、`Jakarta Servlet` | 前端看 `package.json` 的 dependencies/devDependencies；后端看 `pom.xml`；Python 看 `requirements.txt`/`pyproject.toml`；Docker 看 Dockerfile | 找到即证实并附版本/文件行号；文档带主版本（如 Vue 3 / Servlet 6 / MySQL 8）时还要比依赖的实际主版本，不等即证伪；依赖清单存在但没这个依赖即证伪；没有清单 → 存疑 |
| `TREE` | 目录树代码块里的 `├──` / `└──` 条目 | 按缩进栈（父节点 = 最近一个缩进更小的条目，不限 4 列）还原完整相对路径（首行目录名与仓库根同名则忽略，否则当树根前缀），比对文件系统 | 文件存在即证实（目录则看是否目录）；不存在即证伪 |
| `CONFLICT` | 同一 `claim_key` 在文档里两处写的声称值不一致（如 41 条事件 / 3 条事件） | 不需要仓库：抽取时发现同 key 区间完全不相交就补一条 `CONFLICT:<原 key>` | 一律存疑（无法判断哪一处为准，交人工裁决） |
| `GITIGNORE` | 「`db.properties` 已被 `.gitignore` 忽略」「密钥不入库」 | 抽「x 已被 .gitignore 忽略」里的 x（文件名、目录、点文件）；「密钥不入库」记成 `GITIGNORE:secrets` | 读 `.gitignore`（含 `!` 反选、顺序生效）看规则能否覆盖 x → 能则证实；无 `.gitignore` 或规则不覆盖 → 证伪；`secrets` 则扫工作区里 `.env` `id_rsa` `*.pem` `*.key` `.npmrc` 等文件，有未忽略的即证伪，否则证实（`.example`/`.sample`/`.template` 不算） |
| `SECRET_SCAN` | （内置检查，不需要文档声明） | 规则表 = gitleaks 默认配置（`secret/gitleaks.toml`，222 条：`aws-access-token`、`github-pat`、`openai-api-key`、`private-key`、`generic-api-key` …）+ 自补 `generic-sk-key`；扫当前工作区文本文件 | 正则命中 → 取捕获组里的密钥 → 熵阈值 → `gitleaks:allow` 豁免 → 全局/规则级 allowlist（正则、路径、stopword）；全部通过才报，无命中 → 证实；命中 → 证伪并附 `文件:行号` 与打码片段（前 4 后 4）；不查 git 历史、不扫 `release/` 与压缩产物 |

## 词表可配置

抽取用的词表在 `backend/src/main/resources/rules/vocab.json`（`RuleVocab` 加载）：`tech`（技术名词→识别正则）、`dataNouns`（数量名词：cat/event/volunteer/account 各有哪些叫法）、`roleHints` / `roleStop` / `roleSuffixes`、`externalFiles`、`ignoreExts`。加一种说法或一个技术名词改 JSON 即可，不用改 Java；密钥规则在 `secret/gitleaks.toml`。

## 三态定义

| verdict | 含义 | 什么时候给 |
|---|---|---|
| `CONFIRMED` | 证实 | 探针拿到了与声明一致的确定性事实 |
| `REFUTED` | 证伪 | 探针拿到了与声明矛盾的确定性事实（数量不等、文件不存在、源码里没有这个角色） |
| `UNSURE` | 存疑 | 缺少可判定的事实来源：没有 OpenAPI 规格且没有可数的路由注解、没配数据库、连接失败、字典外技术名词、文件被 `.gitignore` 忽略（本就不入库）、文档内矛盾（`CONFLICT`）等 |

**原则：没有证据不下结论。** 拿不到事实的时候写存疑，不写证伪，也不猜。

## claim_key（跨运行比对的键）

| 规则 | key 形式 | 示例 |
|---|---|---|
| FILE | `FILE:<文件名小写>` | `FILE:reset-db.bat` |
| JAR_COUNT / TABLE_COUNT / ENDPOINT_COUNT | 规则名本身 | `TABLE_COUNT` |
| DATA_COUNT | `DATA_COUNT:<noun>`，noun ∈ cat/event/volunteer/account | `DATA_COUNT:cat` |
| NPM_SCRIPT | `NPM_SCRIPT:<脚本名>` | `NPM_SCRIPT:dev` |
| ROLE | `ROLE:<标识>` | `ROLE:ADMIN` |
| TECH | `TECH:<字典键>` | `TECH:vue` |
| TREE | `TREE:<相对路径小写>` | `TREE:backend/pom.xml` |
| CONFLICT | `CONFLICT:<原 key>` | `CONFLICT:TABLE_COUNT` |
| GITIGNORE | `GITIGNORE:<文件名小写>` 或 `GITIGNORE:secrets` | `GITIGNORE:db.properties` |
| SECRET_SCAN | 固定 `SECRET_SCAN:repo` | `SECRET_SCAN:repo` |

同一规则的数量声明（如 `TABLE_COUNT`）在文档里改数字时，key 不变、expected 变，基线对比里呈现为「结论变化」。

一个项目指定多份文档（`README.md, AGENTS.md, docs/design.md`）时，所有 key 前带 `文档路径#` 前缀（如 `docs/design.md#TABLE_COUNT`），避免不同文档的同名声明撞在一起；只写一份时 key 不变。

## 人工裁决

证伪和存疑不是终点。每条声明可以记一条 `adjudication`：

| decision | 含义 |
|---|---|
| `FIX_DOC` | 改文档：声明与代码不一致，改文档 |
| `FIX_CODE` | 补代码：声明应该成立，去补代码 |
| `ACCEPT` | 接受现状：不处理，记录在案 |
| `CONFIRM` | 确认为真：人工复核后确认它成立（把存疑转真） |

裁决只追加不修改，多次裁决按时间都留在卡片上。

## 数量类写法与版本比对

- 阿拉伯数字、中文数字（二~九十九，单独“一”不算以免“一只猫”类叙述）、约数（约/近/左右/余/多，容差 ±20%）、区间（`5~6`、`5到6`）、下界（超过/至少 `≥`）、上界（不到/最多 `≤`）都能抽取，规范成 `NumSpec` 文本（`607`、`约 20`、`5~6`、`≥ 20`、`≤ 20`）后按区间判定。
- `JAR_COUNT` 同句出现体积（`607 个 jar / 23MB`）时记成 `607 / 23MB`，体积比较容差 ±10%（至少 1MB）。
- `TECH` 声明带主版本时（`Vue 3`、`Servlet 6`、`MySQL 8`）与依赖实际版本的主版本比对；依赖写 `^3.5.13`、`8.3.0` 等都能取主版本。
- `ROLE` 扫描时剔除注释（`//`、`/* */`、`--`、`<!-- -->`），保留字符串字面量。
- 抽取排除：引号内、`claimcheck:ignore-start/end` 区段、`claimcheck:ignore-line` 行；疑问句（行尾 `？/?`）也当叙述跳过；每类上限（FILE / TREE 80、TECH 20、DATA_COUNT / ROLE 12、数量类 5）。
- `DATA_COUNT` 的「实例描述」不抽：数字前紧邻「有」「每」（如「删一只有 3 条事件的猫」「每只猫 …」）不当总量声明，也不参与 `CONFLICT` 比对。

## 抽取时的排除

- 引号（`「」`『』`“”`）内的内容是**引用/举例**（如「607 个 jar」「双击 reset-db.bat 就能跑」），不抽取。
- 规则说明表这类「示例不是声明」的段落，用 HTML 注释包起来：
  `<!-- claimcheck:ignore-start -->` … `<!-- claimcheck:ignore-end -->`；单行豁免加 `<!-- claimcheck:ignore-line -->`。
- 许多文档描述运行时生成的文件（如 `%APPDATA%\PingWheel\conversations.json`、`config.json`）；若该文件名命中仓库`.gitignore`，找不到时判**存疑**而非证伪。

## 已知边界 / 误报来源

- 文档里提到**运行时生成**的文件（如 `%APPDATA%\PingWheel\conversations.json`）若未被 `.gitignore` 覆盖，会被判「不存在」——这类应人工裁决为 `ACCEPT` 或改写文档句式。
- 文档里提到**第三方库内部文件**（如 `node_modules/vite/.../client.mjs`）也会被判不存在，因为探针不扫 node_modules。
- `STARTUP.BAT` 等 Tomcat 自带脚本名被排除，不进声明。
- `FILE` 只做名字/路径后缀匹配，不校验文件内容是否与描述一致。
- `ENDPOINT_COUNT` 依赖 OpenAPI 规格，没有规格的项目只能给存疑。
- `DATA_COUNT` 优先对照仓库里的 `.sql` 种子脚本（`INSERT INTO` 元组数），在线库的行数只作参考证据；否则用户平时操作数据库会把正常增长误判成文档错误。若文档描述的是运行一段时间后的库规模，种子口径也可能判成不符。
- 同一类数量声明在一篇文档里只认第一次出现，不处理多处互相矛盾的情况。

# release/ · 成品包（免构建直接跑）

这里放的是构建好的产物，克隆仓库后不装 Maven / Node 也能跑：

| 文件 | 说明 |
|---|---|
| `claimcheck.war` | 后端 war（部署到 Tomcat 10/11，上下文 `/claimcheck`） |
| `dist/` | 前端构建产物（单端口模式下拷进 webapp 根） |
| `sql/schema.sql` | 建库脚本（4 张表） |
| `sql/demo-data.sql` | 演示项目种子（把里面 `@repo` 改成你本机路径后执行） |

## 三步跑起来

1. 建库：
   ```bat
   cmd /c "mysql -uroot -p你的密码 --default-character-set=utf8mb4 < sql\schema.sql"
   ```
2. 配连接：`copy backend\src\main\resources\db.properties.example backend\src\main\resources\db.properties`，改密码。
3. 回到仓库根目录：双击 `preflight.bat`（逐项自检）→ 双击 `start.bat`。

`start.bat` 在 `backend\target\claimcheck.war` 不存在时会自动改用本目录的 `release\claimcheck.war`，
前端优先用 `frontend\dist`，没有就用 `release\dist`，所以不需要构建。

## 想看一次核验

- 演示仓库：`samples/demo-repo`（故意写错的小仓库，37 条声明：证实 28 / 证伪 8 / 存疑 1）。
- 导入演示项目：执行 `sql/demo-data.sql`（先改里面的 `@repo`），项目页会出现 `demo-repo（演示）`。
- 本工具也能核自己：登记仓库根目录 + `README.md`，71 条声明（70 证实 / 0 证伪 / 1 存疑），
  其中「18 个接口」由 `docs/openapi.yaml` 证实，「db.properties 已被 .gitignore 忽略」由 GITIGNORE 探针证实。

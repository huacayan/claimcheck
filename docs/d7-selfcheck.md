# Day 7 交付自查记录（2026-12-26）

本记录对应实训手册 Day 7「论文收尾与交付自查」，只记录实际执行过的命令与可复核的输出。

## 1. 运行环境

| 项 | 实际值 |
|---|---|
| 操作系统 | Windows 11（NT 10.0.26200） |
| JDK | 21.0.1 LTS（`C:\Program Files\Java\jdk-21`） |
| Tomcat | 11.0.22（`C:\Program Files\Java\apache-tomcat-11.0.22\apache-tomcat-11.0.22`） |
| MySQL | 9.4，端口 3306，库 `claimcheck` |
| Node / npm | v25.2.0 / 11.6.2 |

## 2. 干净环境启动自查

不依赖 IDEA、不手工改配置，按 README 的步骤从源码重新构建并部署：

1. 后端打包（受限环境用工程内离线仓库 `lib`）：
   `cd backend && mvn -q -o -Dmaven.repo.local=lib clean package`
   产出 `backend/target/claimcheck.war`（6,379,123 字节）。
2. 前端构建：`cd frontend && npm run build` → `dist/`（`index.html` + `assets/index-*.css`、`assets/index-*.js`）。
3. 部署：把 `claimcheck.war` 放进 `%CATALINA_BASE%\webapps\`，启动 Tomcat 11；war 自动解包后把 `dist/*` 拷进 `webapps/claimcheck\`（单端口模式）。
4. 探活：`GET http://localhost:8080/claimcheck/api/ping` →
   `{"code":0,"msg":"ok","data":{"pong":true,...}}`
5. `preflight.bat` 逐项自检结果：

```
[PASS] JDK found: C:\Program Files\Java\jdk-21
[PASS] Tomcat found: C:\Program Files\Java\apache-tomcat-11.0.22\apache-tomcat-11.0.22
[PASS] claimcheck.war: ...\.run-claimcheck\webapps\claimcheck.war
[PASS] frontend dist: ...\.run-claimcheck\webapps\claimcheck\index.html
[PASS] db.properties present
[PASS] MySQL port 3306 is listening
[PASS] http://localhost:8080/claimcheck/api/ping answered pong
Result: all checks passed.
```

结论：按 README 的命令可从源码构建并稳定启动，7 项自检全部通过。自查完成后已 stop Tomcat，演示前双击 `start.bat` 再启动即可。

## 3. 运行截图写入 paper/assets/

| 文件 | 内容 | 来源 |
|---|---|---|
| `01-home.png` | 项目列表页（全局统计 + 6 个项目卡片 + 搜索/状态筛选） | `#/projects`，库内已有演示数据 |
| `02-demo.png` | 核验报告页（79 条：74/3/2，三态统计、环形图、覆盖率、基线对比） | `#/runs/93`（TNR 流浪猫救助档案） |
| `03-report.png` | 声明卡片与证据（37 条：28/8/1，含证伪项、`文件:行号` 证据、裁决与导出） | `#/runs/95`（samples/demo-repo） |

三张均为本机真实运行界面，命名只用英文小写+数字+短横线，论文中以 `./assets/xxx.png` 相对路径引用。

## 4. 终极交付体检（5 项）

1. **安全检查**：`git ls-files` 中不含 `.env`、`db.properties`、`*.pem`、`*.key`、`id_rsa`；只有 `.env.example` 占位。数据库密码只存在本机 `db.properties`（已 gitignore）。
2. **论文网页预览**：本地 Typora 0.9.47 实测三张 Mermaid 图与三张截图均正常显示；图语法另用 Mermaid 11 验证 parse 通过，适配 GitHub / Gitee 网页端渲染。
3. **文档一致性**：README / AGENTS.md 中的启动命令（`mvn package`、`npm run build`、`start.bat`、`preflight.bat`）与本次实际执行的命令一致；受限环境的 `-o -Dmaven.repo.local=lib` 已在 AGENTS.md「已知坑」注明。
4. **提交过程感**：`git rev-list --count HEAD` 为 40 余次，按天/按模块小步提交。
5. **链接可访问性**：`https://github.com/huacayan/claimcheck` 与 `https://gitee.com/xysymt/claim-cleck` 均返回 200（无需登录）；`raw.githubusercontent.com/huacayan/claimcheck/master/paper/assets/01-home.png` 返回 200，论文截图在网页端不会裂图。注：本机 curl 默认证书校验失败（本机 CA 链问题），加 `-k` 后为 200。

## 5. 复现方式

```
# 建库（cmd 重定向，避免 PowerShell 管道 UTF-8 乱码）
cmd /c "mysql -uroot -p**** --default-character-set=utf8mb4 < sql\schema.sql"
# 后端
cd backend && mvn -q -o -Dmaven.repo.local=lib clean package
# 前端
cd frontend && npm run build
# 部署 + 启动
start.bat        # 已在跑则只开浏览器；首次会建 .run-claimcheck 并部署 war
preflight.bat    # 逐项自检
```

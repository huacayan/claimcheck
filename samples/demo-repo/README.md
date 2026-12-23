# demo-repo · ClaimCheck 自带的最小演示仓库

> 这个仓库是**故意写得不全对**的：用来演示三态结论（证实 / 证伪 / 存疑）。
> 新建项目时把仓库路径选到 `samples/demo-repo`，文档路径留 `README.md`，点一次「运行核验」即可。

技术栈：**Vue 3 + Element Plus** ／ **Jakarta Servlet 6 + Gson + MySQL 8 + Maven**

## 目录

```
demo-repo/
├── README.md
├── package.json
├── backend/
│   ├── pom.xml
│   └── src/main/java/demo/DemoServlet.java
├── sql/
│   └── schema.sql
├── docs/
│   └── api.md
└── reset-db.bat
```

## 数据

灌完后：3 名志愿者 / 5 条事件 / 2 个账号。

## 接口

系统一共 4 个接口。

## 其他

- 表：4 张表。
- 前端脚本：`npm run dev`、`npm run build`。
- 角色：`ADMIN`、`VOLUNTEER`。
- 本地配置 `local.env` 已被 `.gitignore` 忽略。
- 日志 `debug.log` 已被 `.gitignore` 忽略。

双击 `reset-db.bat` 就能建库。

## 已知不一致（供对照）

| 声明 | 实际 |
|---|---|
| `docs/api.md`、`reset-db.bat` | 仓库里没有这两个文件 |
| 4 张表 | `sql/schema.sql` 里只有 3 条 `CREATE TABLE` |
| 4 个接口 | 只有 `@WebServlet`，属 servlet 级注册，数不出接口数 → 存疑 |
| 本地配置 `local.env` 已被 `.gitignore` 忽略 | `.gitignore` 里只有 `*.log`，没有这条规则 |

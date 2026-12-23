-- =============================================================
-- 演示数据：导入后项目页会多出「demo-repo（演示）」这一项
-- 前提：先执行过 sql/schema.sql 建好 claimcheck 库
-- 用法：把下面的 @repo 改成你本机 claimcheck 仓库的绝对路径，再整段执行
--   cmd /c "mysql -uroot -p你的密码 --default-character-set=utf8mb4 < sql\demo-data.sql"
-- 说明：project 表里存的是绝对路径，所以这里用变量留一行让你改；
--      导入后点「运行核验」即可看到三种结论（证实 / 证伪 / 存疑）。
-- =============================================================

USE claimcheck;

SET @repo = 'C:/Users/xusongming/Desktop/claimcheck/samples/demo-repo';

DELETE FROM project WHERE name = 'demo-repo（演示）';

INSERT INTO project (name, repo_path, doc_path)
VALUES ('demo-repo（演示）', @repo, 'README.md');

SELECT project_id, name, repo_path, doc_path FROM project WHERE name = 'demo-repo（演示）';

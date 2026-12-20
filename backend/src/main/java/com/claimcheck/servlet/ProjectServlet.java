package com.claimcheck.servlet;

import com.claimcheck.analyze.Verifier;
import com.claimcheck.common.BizException;
import com.claimcheck.common.WebUtil;
import com.claimcheck.dao.ProjectDao;
import com.claimcheck.dao.RunDao;
import com.claimcheck.model.CheckRun;
import com.claimcheck.model.Project;
import jakarta.servlet.annotation.WebServlet;
import jakarta.servlet.http.HttpServlet;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Paths;
import java.util.List;
import java.util.Map;

@WebServlet("/api/projects/*")
public class ProjectServlet extends HttpServlet {

    private final ProjectDao dao = new ProjectDao();
    private final RunDao runDao = new RunDao();

    @Override
    protected void doGet(HttpServletRequest req, HttpServletResponse resp) throws IOException {
        try {
            String[] seg = WebUtil.segments(req);
            if (seg.length == 0) {
                List<Project> list = dao.list();
                for (Project p : list) attachAndSanitize(p);
                WebUtil.ok(resp, list);
            } else {
                Project p = dao.find(WebUtil.parseId(seg[0], "项目 ID"));
                if (p == null) throw new BizException(404, "项目不存在");
                attachAndSanitize(p);
                WebUtil.ok(resp, p);
            }
        } catch (Exception e) {
            handle(resp, e);
        }
    }

    @Override
    protected void doPost(HttpServletRequest req, HttpServletResponse resp) throws IOException {
        try {
            String[] seg = WebUtil.segments(req);
            if (seg.length == 0) {
                // 新建项目
                Map<String, Object> b = WebUtil.bodyMap(req);
                String name = trim(WebUtil.str(b, "name"));
                String repoPath = trim(WebUtil.str(b, "repoPath"));
                if (name == null || name.isEmpty()) throw new BizException(400, "请填写项目名称");
                if (repoPath == null || repoPath.isEmpty()) throw new BizException(400, "请填写仓库路径");
                if (!Files.isDirectory(Paths.get(repoPath))) throw new BizException(400, "仓库路径不存在：" + repoPath);

                Project p = new Project();
                p.name = name;
                p.repoPath = repoPath;
                p.docPath = orDefault(trim(WebUtil.str(b, "docPath")), "README.md");
                applyDb(p, b, null);
                long id = dao.insert(p);
                Project created = dao.find(id);
                attachAndSanitize(created);
                WebUtil.ok(resp, created);
                return;
            }
            if (seg.length == 2 && "run".equals(seg[1])) {
                long id = WebUtil.parseId(seg[0], "项目 ID");
                Project p = dao.find(id);
                if (p == null) throw new BizException(404, "项目不存在");
                CheckRun run = Verifier.verify(p);
                WebUtil.ok(resp, run);
                return;
            }
            throw new BizException(404, "接口不存在：" + req.getMethod() + " " + req.getRequestURI());
        } catch (Exception e) {
            handle(resp, e);
        }
    }

    @Override
    protected void doPut(HttpServletRequest req, HttpServletResponse resp) throws IOException {
        try {
            String[] seg = WebUtil.segments(req);
            if (seg.length != 1) throw new BizException(404, "接口不存在");
            long id = WebUtil.parseId(seg[0], "项目 ID");
            Project old = dao.find(id);
            if (old == null) throw new BizException(404, "项目不存在");

            Map<String, Object> b = WebUtil.bodyMap(req);
            String name = trim(WebUtil.str(b, "name"));
            String repoPath = trim(WebUtil.str(b, "repoPath"));
            if (name == null || name.isEmpty()) throw new BizException(400, "请填写项目名称");
            if (repoPath == null || repoPath.isEmpty()) throw new BizException(400, "请填写仓库路径");
            if (!Files.isDirectory(Paths.get(repoPath))) throw new BizException(400, "仓库路径不存在：" + repoPath);

            old.name = name;
            old.repoPath = repoPath;
            old.docPath = orDefault(trim(WebUtil.str(b, "docPath")), "README.md");
            applyDb(old, b, old.dbPassword);
            dao.update(old);
            Project updated = dao.find(id);
            attachAndSanitize(updated);
            WebUtil.ok(resp, updated);
        } catch (Exception e) {
            handle(resp, e);
        }
    }

    @Override
    protected void doDelete(HttpServletRequest req, HttpServletResponse resp) throws IOException {
        try {
            String[] seg = WebUtil.segments(req);
            if (seg.length != 1) throw new BizException(404, "接口不存在");
            long id = WebUtil.parseId(seg[0], "项目 ID");
            Project p = dao.find(id);
            if (p == null) throw new BizException(404, "项目不存在");
            dao.delete(id);  // 外键级联删 runs / claims / adjudications
            WebUtil.ok(resp, null);
        } catch (Exception e) {
            handle(resp, e);
        }
    }

    private void attachAndSanitize(Project p) throws Exception {
        p.lastRun = runDao.latest(p.projectId);
        p.dbPassword = null;
        p.hasDb = p.dbUrl != null && !p.dbUrl.isBlank();
    }

    private void applyDb(Project p, Map<String, Object> b, String oldPassword) {
        String dbUrl = trim(WebUtil.str(b, "dbUrl"));
        if (dbUrl == null || dbUrl.isEmpty()) {
            p.dbUrl = null;
            p.dbUser = null;
            p.dbPassword = null;
            return;
        }
        p.dbUrl = dbUrl;
        p.dbUser = trim(WebUtil.str(b, "dbUser"));
        String pw = WebUtil.str(b, "dbPassword");
        if (pw == null || pw.isEmpty()) {
            p.dbPassword = oldPassword;  // 编辑时没重填密码就沿用旧的
        } else {
            p.dbPassword = pw;
        }
    }

    private static String trim(String s) {
        return s == null ? null : s.trim();
    }

    private static String orDefault(String s, String def) {
        return (s == null || s.isEmpty()) ? def : s;
    }

    static void handle(HttpServletResponse resp, Exception e) throws IOException {
        if (e instanceof BizException be) {
            WebUtil.fail(resp, be.getCode(), be.getMessage());
        } else {
            e.printStackTrace();
            WebUtil.fail(resp, 500, "服务器错误：" + e.getMessage());
        }
    }
}

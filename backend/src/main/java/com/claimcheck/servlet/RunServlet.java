package com.claimcheck.servlet;

import com.claimcheck.analyze.ReportExporter;
import com.claimcheck.common.BizException;
import com.claimcheck.common.WebUtil;
import com.claimcheck.dao.ClaimDao;
import com.claimcheck.dao.ProjectDao;
import com.claimcheck.dao.RunDao;
import com.claimcheck.model.CheckRun;
import com.claimcheck.model.Claim;
import com.claimcheck.model.Project;
import jakarta.servlet.annotation.WebServlet;
import jakarta.servlet.http.HttpServlet;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;

import java.io.IOException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

@WebServlet("/api/runs/*")
public class RunServlet extends HttpServlet {

    private final RunDao runDao = new RunDao();
    private final ClaimDao claimDao = new ClaimDao();
    private final ProjectDao projectDao = new ProjectDao();

    @Override
    protected void doGet(HttpServletRequest req, HttpServletResponse resp) throws IOException {
        try {
            String[] seg = WebUtil.segments(req);
            if (seg.length == 0) {
                String pid = req.getParameter("projectId");
                if (pid == null || pid.isBlank()) throw new BizException(400, "缺少 projectId");
                long projectId = WebUtil.parseId(pid, "projectId");
                WebUtil.ok(resp, runDao.listByProject(projectId, 50));
                return;
            }
            long runId = WebUtil.parseId(seg[0], "核验记录 ID");
            if (seg.length == 1) {
                CheckRun run = runDao.find(runId);
                if (run == null) throw new BizException(404, "核验记录不存在");
                List<Claim> claims = claimDao.listByRun(runId);
                Map<String, Object> out = new LinkedHashMap<>();
                out.put("run", run);
                out.put("claims", claims);
                WebUtil.ok(resp, out);
                return;
            }
            if (seg.length == 2 && "compare".equals(seg[1])) {
                WebUtil.ok(resp, compare(runId));
                return;
            }
            if (seg.length == 2 && "export".equals(seg[1])) {
                export(runId, req, resp);
                return;
            }
            throw new BizException(404, "接口不存在");
        } catch (Exception e) {
            ProjectServlet.handle(resp, e);
        }
    }

    @Override
    protected void doPost(HttpServletRequest req, HttpServletResponse resp) throws IOException {
        try {
            String[] seg = WebUtil.segments(req);
            if (seg.length == 2 && "baseline".equals(seg[1])) {
                long runId = WebUtil.parseId(seg[0], "核验记录 ID");
                CheckRun run = runDao.find(runId);
                if (run == null) throw new BizException(404, "核验记录不存在");
                projectDao.setBaseline(run.projectId, runId);
                WebUtil.ok(resp, runDao.find(runId));
                return;
            }
            throw new BizException(404, "接口不存在");
        } catch (Exception e) {
            ProjectServlet.handle(resp, e);
        }
    }

    @Override
    protected void doDelete(HttpServletRequest req, HttpServletResponse resp) throws IOException {
        try {
            String[] seg = WebUtil.segments(req);
            if (seg.length != 1) throw new BizException(404, "接口不存在");
            long runId = WebUtil.parseId(seg[0], "核验记录 ID");
            CheckRun run = runDao.find(runId);
            if (run == null) throw new BizException(404, "核验记录不存在");
            runDao.delete(runId);
            Project p = projectDao.find(run.projectId);
            if (p != null && runId == (p.baselineRunId == null ? -1 : p.baselineRunId)) {
                projectDao.setBaseline(p.projectId, null);
            }
            WebUtil.ok(resp, null);
        } catch (Exception e) {
            ProjectServlet.handle(resp, e);
        }
    }

    /** 导出报告：format=json 给机器读（接 CI / 归档），否则给自包含 HTML；带 Content-Disposition 直接下载 */
    private void export(long runId, HttpServletRequest req, HttpServletResponse resp) throws Exception {
        CheckRun run = runDao.find(runId);
        if (run == null) throw new BizException(404, "核验记录不存在");
        Project p = projectDao.find(run.projectId);
        List<Claim> claims = claimDao.listByRun(runId);
        String fmt = req.getParameter("format");
        boolean json = fmt != null && "json".equalsIgnoreCase(fmt);
        Map<String, Object> cmp = compare(runId);
        String body = json ? ReportExporter.toJson(run, p, claims, cmp) : ReportExporter.toHtml(run, p, claims, cmp);
        resp.setCharacterEncoding("UTF-8");
        resp.setContentType(json ? "application/json;charset=UTF-8" : "text/html;charset=UTF-8");
        String name = "claimcheck-run" + runId + (json ? ".json" : ".html");
        resp.setHeader("Content-Disposition", "attachment; filename=\"" + name + "\"");
        resp.getWriter().write(body);
    }

    /** 与项目基线对比：新增声明、消失声明、结论/数值发生变化的声明 */
    private Map<String, Object> compare(long runId) throws Exception {
        CheckRun run = runDao.find(runId);
        if (run == null) throw new BizException(404, "核验记录不存在");
        Project p = projectDao.find(run.projectId);
        Long baseId = p == null ? null : p.baselineRunId;

        Map<String, Object> out = new LinkedHashMap<>();
        out.put("runId", runId);
        out.put("baselineRunId", baseId);
        out.put("added", new ArrayList<>());
        out.put("removed", new ArrayList<>());
        out.put("changed", new ArrayList<>());

        if (baseId == null || runDao.find(baseId) == null) {
            out.put("status", "NO_BASELINE");
            return out;
        }
        if (baseId == runId) {
            out.put("status", "SELF");
            return out;
        }
        CheckRun base = runDao.find(baseId);
        List<Claim> cur = claimDao.listByRun(runId);
        List<Claim> bs = claimDao.listByRun(baseId);
        Map<String, Claim> curMap = new LinkedHashMap<>();
        for (Claim c : cur) curMap.put(c.claimKey, c);
        Map<String, Claim> baseMap = new LinkedHashMap<>();
        for (Claim c : bs) baseMap.put(c.claimKey, c);

        List<Map<String, Object>> added = new ArrayList<>();
        List<Map<String, Object>> removed = new ArrayList<>();
        List<Map<String, Object>> changed = new ArrayList<>();
        for (Claim c : cur) {
            Claim b = baseMap.get(c.claimKey);
            if (b == null) {
                added.add(item(c));
            } else if (!Objects.equals(b.verdict, c.verdict)
                    || !Objects.equals(b.expected, c.expected)
                    || !Objects.equals(b.actual, c.actual)) {
                Map<String, Object> m = item(c);
                m.put("fromVerdict", b.verdict);
                m.put("toVerdict", c.verdict);
                m.put("fromExpected", b.expected);
                m.put("toExpected", c.expected);
                m.put("fromActual", b.actual);
                m.put("toActual", c.actual);
                changed.add(m);
            }
        }
        for (Claim b : bs) {
            if (!curMap.containsKey(b.claimKey)) removed.add(item(b));
        }
        out.put("status", "OK");
        out.put("baselineCreatedAt", base.createdAt);
        out.put("added", added);
        out.put("removed", removed);
        out.put("changed", changed);
        return out;
    }

    private static Map<String, Object> item(Claim c) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("claimId", c.claimId);
        m.put("claimKey", c.claimKey);
        m.put("ruleId", c.ruleId);
        m.put("claimText", c.claimText);
        m.put("docLine", c.docLine);
        m.put("verdict", c.verdict);
        m.put("expected", c.expected);
        m.put("actual", c.actual);
        return m;
    }
}

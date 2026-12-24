package com.claimcheck.analyze;

import com.claimcheck.model.CheckRun;
import com.claimcheck.model.Claim;
import com.claimcheck.model.Project;
import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonObject;

import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * 报告导出：一份 JSON（给机器读，接 CI / 归档）与一份自包含 HTML（给人看，带样式、可直接存档或打印）。
 * 只从 run / claims 渲染，不再查库，也不改任何数据。
 */
public final class ReportExporter {

    private ReportExporter() { }

    private static final Gson PRETTY = new GsonBuilder().setPrettyPrinting().disableHtmlEscaping().create();
    private static final DateTimeFormatter TS = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss");

    // ------------------------------------------------------------------ JSON

    public static String toJson(CheckRun run, Project project, List<Claim> claims) {
        return toJson(run, project, claims, null);
    }

    public static String toJson(CheckRun run, Project project, List<Claim> claims, Map<String, Object> compare) {
        JsonObject root = new JsonObject();
        root.addProperty("tool", "ClaimCheck");
        root.addProperty("exportedAt", LocalDateTime.now().format(TS));
        JsonObject r = new JsonObject();
        r.addProperty("runId", run.runId);
        r.addProperty("projectId", run.projectId);
        r.addProperty("projectName", run.projectName);
        r.addProperty("docPath", run.docPath);
        r.addProperty("docSha256", run.docSha256);
        r.addProperty("docChars", run.docChars);
        r.addProperty("total", run.total);
        r.addProperty("confirmed", run.confirmed);
        r.addProperty("refuted", run.refuted);
        r.addProperty("unsure", run.unsure);
        r.addProperty("durationMs", run.durationMs);
        r.addProperty("createdAt", run.createdAt);
        r.addProperty("isBaseline", Boolean.TRUE.equals(run.isBaseline));
        root.add("run", r);
        if (project != null) {
            JsonObject p = new JsonObject();
            p.addProperty("projectId", project.projectId);
            p.addProperty("name", project.name);
            p.addProperty("repoPath", project.repoPath);
            p.addProperty("docPath", project.docPath);
            root.add("project", p);
        }
        root.add("claims", PRETTY.toJsonTree(claims));
        if (compare != null) root.add("compare", PRETTY.toJsonTree(compare));
        return PRETTY.toJson(root);
    }

    // ------------------------------------------------------------------ HTML

    public static String toHtml(CheckRun run, Project project, List<Claim> claims) {
        return toHtml(run, project, claims, null);
    }

    public static String toHtml(CheckRun run, Project project, List<Claim> claims, Map<String, Object> compare) {
        String title = "ClaimCheck 报告 · " + esc(run.projectName == null ? ("#" + run.projectId) : run.projectName) + " #" + run.runId;
        StringBuilder sb = new StringBuilder(16_000);
        sb.append("<!doctype html><html lang=\"zh-CN\"><head><meta charset=\"utf-8\">");
        sb.append("<meta name=\"viewport\" content=\"width=device-width, initial-scale=1\">");
        sb.append("<title>").append(title).append("</title>");
        sb.append("<style>").append(CSS).append("</style></head><body>");

        sb.append("<header><div class=\"crumb\">ClaimCheck · 文档声明与代码事实一致性核验</div>");
        sb.append("<h1>").append(esc(run.projectName == null ? ("项目 #" + run.projectId) : run.projectName)).append("</h1>");
        sb.append("<div class=\"meta\">文档 <span class=\"mono\">").append(esc(run.docPath)).append("</span>")
                .append(" · 核验 #").append(run.runId)
                .append(" · ").append(esc(run.createdAt)).append(" · 用时 ").append(run.durationMs).append(" ms")
                .append(" · 文档 ").append(run.docChars).append(" 字符");
        if (Boolean.TRUE.equals(run.isBaseline)) sb.append(" · <span class=\"chip blue\">当前基线</span>");
        sb.append("</div>");
        if (project != null) {
            sb.append("<div class=\"meta\">仓库 <span class=\"mono\">").append(esc(project.repoPath)).append("</span></div>");
        }
        sb.append("</header>");

        sb.append("<section class=\"stats\">");
        stat(sb, "total", run.total, "声明总数");
        stat(sb, "green", run.confirmed, "证实");
        stat(sb, "red", run.refuted, "证伪");
        stat(sb, "amber", run.unsure, "存疑");
        sb.append("</section>");

        appendDiff(sb, compare);

        // 按结论分组：证伪 → 存疑 → 证实
        List<Claim> ordered = new ArrayList<>();
        for (String v : new String[]{ProbeResult.REFUTED, ProbeResult.UNSURE, ProbeResult.CONFIRMED}) {
            for (Claim c : claims) if (v.equals(c.verdict)) ordered.add(c);
        }
        sb.append("<section class=\"claims\">");
        for (Claim c : ordered) {
            sb.append(claimCard(c));
        }
        sb.append("</section>");

        sb.append("<footer>生成于 ").append(esc(LocalDateTime.now().format(TS)))
                .append(" · 由 ClaimCheck 导出 · 三态口径：证实用探针拿到一致事实；证伪拿到矛盾事实；存疑缺少可判定的数据源。</footer>");
        sb.append("</body></html>");
        return sb.toString();
    }

    /** 基线对比段（status=OK 时才写）：新增 / 消失 / 结论变化 */
    @SuppressWarnings("unchecked")
    private static void appendDiff(StringBuilder sb, Map<String, Object> compare) {
        if (compare == null || !"OK".equals(compare.get("status"))) return;
        List<Map<String, Object>> added = (List<Map<String, Object>>) compare.getOrDefault("added", List.of());
        List<Map<String, Object>> removed = (List<Map<String, Object>>) compare.getOrDefault("removed", List.of());
        List<Map<String, Object>> changed = (List<Map<String, Object>>) compare.getOrDefault("changed", List.of());
        sb.append("<section class=\"diff\"><h2>相对基线 #").append(esc(compare.get("baselineRunId"))).append("</h2>");
        sb.append("<div class=\"meta\"><span class=\"chip\">新增 ").append(added.size()).append("</span> ")
                .append("<span class=\"chip\">消失 ").append(removed.size()).append("</span> ")
                .append("<span class=\"chip\">结论变化 ").append(changed.size()).append("</span></div>");
        if (added.isEmpty() && removed.isEmpty() && changed.isEmpty()) {
            sb.append("<p class=\"meta\">与基线完全一致。</p></section>");
            return;
        }
        sb.append("<ul class=\"dlist\">");
        for (Map<String, Object> it : added) sb.append("<li><span class=\"chip green\">新增</span> ").append(diffItem(it)).append("</li>");
        for (Map<String, Object> it : removed) sb.append("<li><span class=\"chip\">消失</span> ").append(diffItem(it)).append("</li>");
        for (Map<String, Object> it : changed) {
            sb.append("<li><span class=\"chip amber\">变化</span> ").append(esc(it.get("ruleId"))).append(" <span class=\"mono\">").append(esc(it.get("claimKey"))).append("</span> ")
                    .append(esc(it.get("fromExpected"))).append(" → ").append(esc(it.get("toExpected")))
                    .append("（").append(esc(verdictCn(String.valueOf(it.get("fromVerdict"))))).append(" → ")
                    .append(esc(verdictCn(String.valueOf(it.get("toVerdict"))))).append("）</li>");
        }
        sb.append("</ul></section>");
    }

    private static String diffItem(Map<String, Object> it) {
        return esc(it.get("ruleId")) + " <span class=\"mono\">" + esc(it.get("claimKey")) + "</span> "
                + "<span class=\"badge v-" + String.valueOf(it.get("verdict")).toLowerCase() + "\">" + esc(verdictCn(String.valueOf(it.get("verdict")))) + "</span> "
                + "声称 " + esc(it.get("expected")) + " / 实查 " + esc(it.get("actual"));
    }

    private static void stat(StringBuilder sb, String cls, int n, String label) {
        sb.append("<div class=\"stat ").append(cls).append("\"><div class=\"n\">").append(n)
                .append("</div><div class=\"l\">").append(label).append("</div></div>");
    }

    private static String claimCard(Claim c) {
        String v = c.verdict == null ? "" : c.verdict.toLowerCase();
        StringBuilder sb = new StringBuilder();
        sb.append("<article class=\"claim vc-").append(v).append("\">");
        sb.append("<div class=\"chead\"><span class=\"badge v-").append(v).append("\">").append(esc(verdictCn(c.verdict))).append("</span>");
        sb.append("<span class=\"rule\">").append(esc(c.ruleId)).append("</span>");
        if (c.docLine != null) sb.append("<span class=\"line\">").append(esc(c.docPath == null ? "" : c.docPath + ":")).append("第 ").append(c.docLine).append(" 行</span>");
        sb.append("<span class=\"key mono\">").append(esc(c.claimKey)).append("</span></div>");
        if (c.claimText != null) sb.append("<pre class=\"text\">").append(esc(c.claimText)).append("</pre>");
        sb.append("<div class=\"kv\"><span>文档声称</span><b>").append(esc(c.expected)).append("</b>");
        sb.append("<span>探针实查</span><b>").append(esc(c.actual)).append("</b></div>");
        if (c.evidence != null && !c.evidence.isEmpty()) {
            sb.append("<ul class=\"ev\">");
            for (Claim.Evidence e : c.evidence) {
                sb.append("<li>");
                sb.append("<span class=\"kind\">").append("file".equals(e.kind) ? "文件" : "探针").append("</span>");
                if (e.path != null) {
                    sb.append("<code>").append(esc(e.path));
                    if (e.line != null) sb.append(":").append(e.line);
                    sb.append("</code>");
                }
                if (e.detail != null) sb.append(" ").append(esc(e.detail));
                if (e.excerpt != null && !e.excerpt.isEmpty()) {
                    sb.append("<pre class=\"excerpt\">").append(esc(e.excerpt)).append("</pre>");
                }
                sb.append("</li>");
            }
            sb.append("</ul>");
        }
        if (c.adjudications != null && !c.adjudications.isEmpty()) {
            sb.append("<ul class=\"adj\">");
            for (var a : c.adjudications) {
                sb.append("<li><span class=\"chip\">").append(esc(decisionCn(a.decision))).append("</span> ")
                        .append(esc(a.note == null ? "" : a.note)).append(" <span class=\"t\">").append(esc(a.createdAt)).append("</span></li>");
            }
            sb.append("</ul>");
        }
        sb.append("</article>");
        return sb.toString();
    }

    private static String verdictCn(String v) {
        if (ProbeResult.CONFIRMED.equals(v)) return "证实";
        if (ProbeResult.REFUTED.equals(v)) return "证伪";
        if (ProbeResult.UNSURE.equals(v)) return "存疑";
        return v == null ? "" : v;
    }

    private static String decisionCn(String d) {
        if (d == null) return "";
        return switch (d) {
            case "FIX_DOC" -> "改文档";
            case "FIX_CODE" -> "补代码";
            case "ACCEPT" -> "接受现状";
            case "CONFIRM" -> "确认为真";
            default -> d;
        };
    }

    private static String esc(Object o) {
        if (o == null) return "";
        String s = String.valueOf(o);
        return s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\"", "&quot;");
    }

    private static final String CSS = ""
            + "*{box-sizing:border-box}"
            + "body{margin:0;padding:28px 20px 40px;font:14px/1.6 -apple-system,'Segoe UI','Microsoft YaHei',sans-serif;color:#0f172a;background:#f8fafc}"
            + "header,section,footer{max-width:960px;margin:0 auto}"
            + ".crumb{color:#64748b;font-size:12px;letter-spacing:.04em}"
            + "h1{margin:6px 0 4px;font-size:22px}"
            + ".meta{color:#64748b;font-size:12px;margin-bottom:2px}"
            + ".mono{font-family:Consolas,'Cascadia Mono',monospace;font-size:12px}"
            + ".chip{display:inline-block;padding:1px 8px;border-radius:999px;background:#e2e8f0;font-size:12px}"
            + ".chip.green{background:#dcfce7;color:#15803d}.chip.amber{background:#fef3c7;color:#b45309}"
            + ".diff{background:#fff;border:1px solid #e2e8f0;border-radius:10px;padding:10px 14px;margin-bottom:14px}"
            + ".diff h2{margin:0 0 6px;font-size:15px}"
            + ".dlist{margin:6px 0 0;padding-left:18px;font-size:12px;color:#334155}"
            + ".dlist li{margin-bottom:3px}"
            + ".chip.blue{background:#dbeafe;color:#1d4ed8}"
            + ".stats{display:flex;gap:12px;margin:18px auto 20px}"
            + ".stat{flex:1;background:#fff;border:1px solid #e2e8f0;border-radius:12px;padding:12px 14px}"
            + ".stat .n{font-size:24px;font-weight:700}"
            + ".stat .l{color:#64748b;font-size:12px}"
            + ".stat.green .n{color:#16a34a}.stat.red .n{color:#dc2626}.stat.amber .n{color:#d97706}"
            + ".claim{background:#fff;border:1px solid #e2e8f0;border-left:4px solid #cbd5e1;border-radius:10px;padding:12px 14px;margin-bottom:10px}"
            + ".claim.vc-refuted{border-left-color:#dc2626}.claim.vc-unsure{border-left-color:#d97706}.claim.vc-confirmed{border-left-color:#16a34a}"
            + ".chead{display:flex;gap:10px;align-items:center;flex-wrap:wrap;font-size:12px}"
            + ".badge{padding:1px 8px;border-radius:6px;font-weight:600}"
            + ".badge.v-refuted{background:#fee2e2;color:#b91c1c}.badge.v-unsure{background:#fef3c7;color:#b45309}.badge.v-confirmed{background:#dcfce7;color:#15803d}"
            + ".rule{background:#f1f5f9;padding:1px 6px;border-radius:6px}.line{color:#64748b}.key{color:#64748b;margin-left:auto}"
            + ".text{margin:8px 0 6px;padding:8px 10px;background:#f8fafc;border-radius:6px;white-space:pre-wrap;word-break:break-word;font-size:12px}"
            + ".kv{display:flex;gap:8px;flex-wrap:wrap;align-items:baseline;font-size:13px;margin-bottom:4px}"
            + ".kv span{color:#64748b;font-size:12px}.kv b{margin-right:12px}"
            + ".ev{margin:4px 0 0;padding-left:18px;font-size:12px;color:#334155}"
            + ".ev code{background:#f1f5f9;padding:1px 5px;border-radius:4px}"
            + ".ev .kind{display:inline-block;background:#e2e8f0;border-radius:4px;padding:0 5px;margin-right:4px;font-size:11px}"
            + ".excerpt{margin:4px 0 4px;padding:6px 8px;background:#f8fafc;border-radius:4px;white-space:pre-wrap;word-break:break-word}"
            + ".adj{margin:6px 0 0;padding-left:18px;font-size:12px}.adj .t{color:#94a3b8}"
            + "footer{color:#94a3b8;font-size:12px;margin-top:24px;padding-top:12px;border-top:1px solid #e2e8f0}"
            + "pre{margin:0}";
}

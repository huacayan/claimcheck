package com.claimcheck.analyze;

import com.claimcheck.model.Project;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import java.nio.file.Files;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.ResultSet;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 确定性探针：一条声明 → 去仓库/数据库里取事实 → 三态结论。
 * 原则：拿得到证据才下结论，拿不到写「存疑」，不拿猜测当结论。
 */
public final class Probes {

    private Probes() { }

    public static ProbeResult run(RepoContext ctx, Project project, ClaimDraft d) {
        try {
            switch (d.ruleId) {
                case "FILE":
                    return fileExists(ctx, d);
                case "JAR_COUNT":
                    return jarCount(ctx, d);
                case "TABLE_COUNT":
                    return tableCount(ctx, d);
                case "ENDPOINT_COUNT":
                    return endpointCount(ctx, d);
                case "DATA_COUNT":
                    return dataCount(ctx, project, d);
                case "NPM_SCRIPT":
                    return npmScript(ctx, d);
                case "ROLE":
                    return roleExists(ctx, d);
                case "TECH":
                    return tech(ctx, d);
                case "TREE":
                    return treePath(ctx, d);
                case "CONFLICT":
                    return conflictProbe(d);
                case "GITIGNORE":
                    return gitIgnoreProbe(ctx, d);
                default:
                    return ProbeResult.unsure("未实现的规则类型：" + d.ruleId);
            }
        } catch (Exception e) {
            return ProbeResult.unsure("探针异常").ev("probe", null, null, null,
                    e.getClass().getSimpleName() + ": " + e.getMessage());
        }
    }

    // ------------------------------------------------------------------ FILE

    private static ProbeResult fileExists(RepoContext ctx, ClaimDraft d) {
        String name = d.expected.replace('\\', '/').toLowerCase();
        String needle = "/" + name;
        List<String> hits = new ArrayList<>();
        for (String f : ctx.files()) {
            String lf = f.toLowerCase();
            if (lf.equals(name) || lf.endsWith(needle)) {
                hits.add(f);
                if (hits.size() >= 3) break;
            }
        }
        if (!hits.isEmpty()) {
            ProbeResult r = ProbeResult.confirmed("存在").ev("probe", null, null, null, "在仓库中找到匹配文件：" + hits.get(0));
            for (String h : hits) r.ev("file", h, null, null, "文件存在");
            return r;
        }
        if (gitIgnored(ctx, name)) {
            return ProbeResult.unsure("被 .gitignore 忽略").ev("probe", null, null, null,
                    "仓库中找不到 " + d.expected + "；该文件名命中 .gitignore（本地/生成文件，本就不入库）");
        }
        return ProbeResult.refuted("不存在").ev("probe", null, null, null,
                "在仓库（排除 node_modules / target / dist 等构建目录）中找不到 " + d.expected);
    }

    /** 被仓库 .gitignore 忽略的文件本来就不入库：找不到时不能判「文档有误」。支持 ! 反选、** 与目录模式 */
    private static boolean gitIgnored(RepoContext ctx, String relPath) {
        String text = ctx.read(".gitignore", 200_000);
        if (text == null) return false;
        String path = relPath.toLowerCase();
        String base = path.contains("/") ? path.substring(path.lastIndexOf('/') + 1) : path;
        boolean ignored = false;
        for (String ln : text.split("\r?\n")) {
            String p = ln.trim();
            if (p.isEmpty() || p.startsWith("#")) continue;
            boolean neg = p.startsWith("!");
            if (neg) p = p.substring(1).trim();
            if (p.isEmpty()) continue;
            boolean dirOnly = p.endsWith("/");
            if (dirOnly) p = p.substring(0, p.length() - 1);
            boolean anchored = p.startsWith("/");
            if (anchored) p = p.substring(1);
            p = p.toLowerCase();
            if (p.isEmpty()) continue;
            Pattern rx = glob(p);
            boolean hit;
            if (p.contains("/") || anchored) {
                hit = rx.matcher(path).matches()
                        || path.startsWith(p + "/")
                        || path.contains("/" + p + "/");
            } else if (dirOnly) {
                hit = path.equals(p) || path.startsWith(p + "/") || path.contains("/" + p + "/")
                        || rx.matcher(base).matches();
            } else {
                hit = rx.matcher(base).matches();
            }
            if (hit) ignored = !neg;
        }
        return ignored;
    }

    private static Pattern glob(String g) {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < g.length(); i++) {
            char c = g.charAt(i);
            if (c == '*') {
                if (i + 1 < g.length() && g.charAt(i + 1) == '*') { sb.append(".*"); i++; }
                else sb.append("[^/]*");
            } else if (c == '?') {
                sb.append("[^/]");
            } else {
                sb.append(Pattern.quote(String.valueOf(c)));
            }
        }
        return Pattern.compile(sb.toString());
    }

    // ------------------------------------------------------------- JAR_COUNT

    private static ProbeResult jarCount(RepoContext ctx, ClaimDraft d) {
        NumSpec spec = NumSpec.parse(d.expected);
        if (spec == null) {
            return ProbeResult.unsure("声明解析不了").ev("probe", null, null, null, "无法解析声明值：" + d.expected);
        }
        List<String> jars = new ArrayList<>();
        long bytes = 0;
        for (String f : ctx.files()) {
            String lf = f.toLowerCase();
            if (lf.endsWith(".jar") && (lf.contains("/lib/") || lf.startsWith("lib/"))) {
                jars.add(f);
                try { bytes += Files.size(ctx.root.resolve(f)); } catch (Exception ignored) { }
            }
        }
        if (jars.isEmpty()) {
            return ProbeResult.unsure("没有 lib 目录 jar").ev("probe", null, null, null,
                    "仓库里没有发现 lib 目录下的 jar 文件");
        }
        int count = jars.size();
        double mb = bytes / 1024.0 / 1024.0;
        Double sizeClaim = parseSizeMB(d.expected);
        boolean countOk = spec.matches(count);
        boolean sizeOk = true;
        if (sizeClaim != null) {
            double tol = Math.max(1.0, sizeClaim * 0.10);
            sizeOk = Math.abs(mb - sizeClaim) <= tol;
        }
        String mbText = String.format(java.util.Locale.ROOT, "%.1f", mb);
        String actual = count + " 个";
        if (sizeClaim != null) actual += " / " + mbText + "MB";
        ProbeResult r = (countOk && sizeOk) ? ProbeResult.confirmed(actual) : ProbeResult.refuted(actual);
        r.ev("probe", null, null, null, "在 lib 目录下数到 " + count + " 个 jar，合计约 " + mbText + " MB"
                + (sizeClaim != null ? "（文档写 " + d.expected + "，体积比较容差 10%）" : ""));
        for (int i = 0; i < Math.min(3, jars.size()); i++) r.ev("file", jars.get(i), null, null, "jar 文件");
        return r;
    }

    /** 从 “607 / 23MB” 这类声明里取体积（MB）；没有则 null */
    private static Double parseSizeMB(String expected) {
        if (expected == null) return null;
        int ix = expected.indexOf(" / ");
        if (ix < 0) return null;
        String s = expected.substring(ix + 3).trim().toUpperCase(java.util.Locale.ROOT);
        try {
            if (s.endsWith("GB")) return Double.parseDouble(s.substring(0, s.length() - 2)) * 1024.0;
            if (s.endsWith("MB")) return Double.parseDouble(s.substring(0, s.length() - 2));
        } catch (Exception ignored) { }
        return null;
    }

    // ----------------------------------------------------------- TABLE_COUNT

    private static ProbeResult tableCount(RepoContext ctx, ClaimDraft d) {
        NumSpec spec = NumSpec.parse(d.expected);
        if (spec == null) {
            return ProbeResult.unsure("声明解析不了").ev("probe", null, null, null, "无法解析声明值：" + d.expected);
        }
        Pattern p = Pattern.compile("(?i)CREATE\\s+TABLE\\s+(?:IF\\s+NOT\\s+EXISTS\\s+)?[`\"\\[]?([A-Za-z0-9_]+)");
        LinkedHashMap<String, String[]> tables = new LinkedHashMap<>();
        for (String f : ctx.files()) {
            if (!f.toLowerCase().endsWith(".sql")) continue;
            String text = ctx.read(f);
            if (text == null) continue;
            Matcher m = p.matcher(text);
            while (m.find()) {
                String name = m.group(1).toLowerCase();
                if (!tables.containsKey(name)) {
                    tables.put(name, new String[]{f, String.valueOf(1 + countLines(text, m.start()))});
                }
            }
        }
        if (tables.isEmpty()) {
            return ProbeResult.unsure("未找到 .sql").ev("probe", null, null, null,
                    "仓库里没有包含 CREATE TABLE 的 .sql 文件，无法核对表数量");
        }
        int count = tables.size();
        String actual = count + " 张";
        ProbeResult r = spec.matches(count) ? ProbeResult.confirmed(actual) : ProbeResult.refuted(actual);
        r.ev("probe", null, null, null, "扫描 sql 文件里的 CREATE TABLE（按表名去重）：" + String.join("、", tables.keySet()));
        int n = 0;
        for (Map.Entry<String, String[]> e : tables.entrySet()) {
            if (n++ >= 6) break;
            r.ev("file", e.getValue()[0], parseInt(e.getValue()[1], 1), "CREATE TABLE " + e.getKey(), null);
        }
        return r;
    }

    // -------------------------------------------------------- ENDPOINT_COUNT

    private static ProbeResult endpointCount(RepoContext ctx, ClaimDraft d) {
        NumSpec spec = NumSpec.parse(d.expected);
        if (spec == null) {
            return ProbeResult.unsure("声明解析不了").ev("probe", null, null, null, "无法解析声明值：" + d.expected);
        }
        List<String> specs = new ArrayList<>();
        for (String f : ctx.files()) {
            String lf = f.toLowerCase();
            if ((lf.contains("openapi") || lf.contains("swagger"))
                    && (lf.endsWith(".json") || lf.endsWith(".yaml") || lf.endsWith(".yml"))) {
                specs.add(f);
            }
        }
        if (specs.isEmpty()) {
            return endpointFromAnnotations(ctx, spec);
        }
        String specFile = specs.get(0);
        String text = ctx.read(specFile);
        if (text == null) {
            return ProbeResult.unsure("规格文件读不到").ev("probe", null, null, null, "读取 " + specFile + " 失败");
        }
        int count = 0;
        if (specFile.toLowerCase().endsWith(".json")) {
            Matcher m = Pattern.compile("(?i)\"(get|post|put|delete|patch|head|options)\"\\s*:\\s*\\{").matcher(text);
            while (m.find()) count++;
        } else {
            Matcher m = Pattern.compile("(?m)^\\s+(get|post|put|delete|patch|head|options)\\s*:\\s*$").matcher(text);
            while (m.find()) count++;
        }
        String actual = count + " 个";
        ProbeResult r = spec.matches(count) ? ProbeResult.confirmed(actual) : ProbeResult.refuted(actual);
        r.ev("file", specFile, null, null, "统计 OpenAPI paths 下的 HTTP 方法数：" + count);
        return r;
    }

    /**
     * 没有 OpenAPI 规格时的退化数据源：只数路由级注解（@GetMapping / @PostMapping / @RequestMapping 的路径）。
     * @WebServlet 与 web.xml 的 url-pattern 是 servlet 级的（一个 Servlet 可分发多个动作），
     * 拿它当接口数会误判，只在存疑说明里当参考。
     */
    private static ProbeResult endpointFromAnnotations(RepoContext ctx, NumSpec spec) {
        Pattern ann = Pattern.compile("@(?:Get|Post|Put|Delete|Patch)Mapping|@RequestMapping");
        Map<String, String> consts = stringConstants(ctx);
        List<String> paths = new ArrayList<>();
        List<String[]> ev = new ArrayList<>();
        Set<String> uniq = new LinkedHashSet<>();
        for (String f : ctx.files()) {
            String lf = f.toLowerCase();
            if (!lf.endsWith(".java") && !lf.endsWith(".kt")) continue;
            String text = ctx.read(f);
            if (text == null) continue;
            Matcher m = ann.matcher(text);
            while (m.find()) {
                int open = m.end();
                while (open < text.length() && Character.isWhitespace(text.charAt(open))) open++;
                if (open >= text.length() || text.charAt(open) != '(') continue;
                int close = matchingParen(text, open);
                if (close < 0) continue;
                String args = text.substring(open + 1, close);
                for (String pth : pathsInArgs(args, consts)) {
                    String key = f + "#" + pth;
                    if (uniq.add(key)) {
                        paths.add(pth);
                        ev.add(new String[]{f, String.valueOf(1 + countLines(text, m.start()))});
                    }
                }
            }
        }
        if (paths.isEmpty()) {
            int webXmlPatterns = webXmlUrlPatterns(ctx);
            int servletAnns = countMatches(ctx, "(?m)@WebServlet\\s*\\(");
            StringBuilder extra = new StringBuilder();
            if (servletAnns > 0 || webXmlPatterns > 0) {
                extra.append("；仓库里有 ");
                if (servletAnns > 0) extra.append("@WebServlet ").append(servletAnns).append(" 处");
                if (servletAnns > 0 && webXmlPatterns > 0) extra.append("、");
                if (webXmlPatterns > 0) extra.append("web.xml url-pattern ").append(webXmlPatterns).append(" 条");
                extra.append("，但这些是 servlet 级注册，一个 Servlet 可分发多个动作，不能当接口数");
            }
            return ProbeResult.unsure("无法自动核验").ev("probe", null, null, null,
                    "仓库中没有 OpenAPI/Swagger 规格文件，也没有可数的路由级注解（@GetMapping / @PostMapping / @RequestMapping）；"
                            + "文档里的接口清单是自然语言，无法作为机器可读契约核对数量" + extra);
        }
        int count = paths.size();
        String actual = count + " 个";
        ProbeResult r = spec.matches(count) ? ProbeResult.confirmed(actual) : ProbeResult.refuted(actual);
        r.ev("probe", null, null, null,
                "没有 OpenAPI 规格，改为统计源码里的路由级注解（@GetMapping/@PostMapping/@RequestMapping 的路径）：" + count + " 处");
        for (int i = 0; i < Math.min(6, ev.size()); i++) {
            r.ev("file", ev.get(i)[0], parseInt(ev.get(i)[1], 1), paths.get(i), null);
        }
        return r;
    }

    /** 从注解参数里取出路径：字符串字面量（以 / 开头）与可解析的常量引用（X / Cls.X） */
    private static List<String> pathsInArgs(String args, Map<String, String> consts) {
        List<String> out = new ArrayList<>();
        Matcher lit = Pattern.compile("\"([^\"]+)\"").matcher(args);
        while (lit.find()) {
            String v = lit.group(1);
            if (v.startsWith("/")) out.add(v);
        }
        if (!out.isEmpty()) return out;
        // 没有字面量时试着解常量引用（@RequestMapping(ApiPaths.BASE) / @WebServlet(ROOT)）
        Matcher id = Pattern.compile("(?<![\\w.])(?:[A-Z][A-Za-z0-9_]*\\.)?([A-Z_][A-Z0-9_]*)").matcher(args);
        while (id.find()) {
            String v = consts.get(id.group(1));
            if (v != null && v.startsWith("/")) out.add(v);
        }
        return out;
    }

    /** 收集源码里的字符串常量：`static final String NAME = "/x"` 这类，供注解里的常量引用解析 */
    private static Map<String, String> stringConstants(RepoContext ctx) {
        Map<String, String> out = new LinkedHashMap<>();
        Pattern p = Pattern.compile("(?m)^\\s*(?:public|private|protected)?\\s*(?:static\\s+)?(?:final\\s+)?String\\s+([A-Z_][A-Z0-9_]*)\\s*=\\s*\"([^\"]+)\"");
        for (String f : ctx.files()) {
            String lf = f.toLowerCase();
            if (!lf.endsWith(".java") && !lf.endsWith(".kt")) continue;
            String text = ctx.read(f, 200_000);
            if (text == null) continue;
            Matcher m = p.matcher(text);
            while (m.find()) out.putIfAbsent(m.group(1), m.group(2));
        }
        return out;
    }

    /** 找与 openIdx 处 '(' 配对的 ')'（跳过字符串与字符字面量） */
    private static int matchingParen(String text, int openIdx) {
        int depth = 0;
        for (int i = openIdx; i < text.length(); i++) {
            char c = text.charAt(i);
            if (c == '"') {
                i++;
                while (i < text.length() && text.charAt(i) != '"') {
                    if (text.charAt(i) == '\\') i++;
                    i++;
                }
                continue;
            }
            if (c == '(') depth++;
            else if (c == ')') {
                depth--;
                if (depth == 0) return i;
            }
        }
        return -1;
    }

    /** 数仓库 web.xml 里的 servlet url-pattern 条数（仅用于存疑时的说明证据） */
    private static int webXmlUrlPatterns(RepoContext ctx) {
        int n = 0;
        for (String f : ctx.files()) {
            String lf = f.toLowerCase();
            if (!lf.endsWith("/web.xml") && !lf.equals("web.xml")) continue;
            String text = ctx.read(f, 200_000);
            if (text == null) continue;
            Matcher m = Pattern.compile("<url-pattern>").matcher(text);
            while (m.find()) n++;
        }
        return n;
    }

    /** 统计整个仓库源码里某个正则的出现次数（用于存疑说明证据） */
    private static int countMatches(RepoContext ctx, String regex) {
        Pattern p = Pattern.compile(regex);
        int n = 0;
        for (String f : ctx.files()) {
            String lf = f.toLowerCase();
            if (!lf.endsWith(".java") && !lf.endsWith(".kt")) continue;
            String text = ctx.read(f, 200_000);
            if (text == null) continue;
            Matcher m = p.matcher(text);
            while (m.find()) n++;
        }
        return n;
    }

    // ------------------------------------------------------------- DATA_COUNT

    private static ProbeResult dataCount(RepoContext ctx, Project p, ClaimDraft d) {
        NumSpec spec = NumSpec.parse(d.expected);
        if (spec == null) {
            return ProbeResult.unsure("声明解析不了").ev("probe", null, null, null, "无法解析声明值：" + d.expected);
        }
        int cut = d.claimKey.lastIndexOf("DATA_COUNT:");
        String noun = cut >= 0 ? d.claimKey.substring(cut + "DATA_COUNT:".length()) : "";
        List<String> candidates = switch (noun) {
            case "cat" -> List.of("cat", "cats");
            case "event" -> List.of("event", "events");
            case "volunteer" -> List.of("volunteer", "volunteers");
            case "account" -> List.of("sys_user", "user", "users", "account");
            default -> List.of(noun);
        };

        // 1) 优先对照种子脚本：文档里的“灌完后 N 条”说的是 data.sql 的结果，不是随时会变的在线库
        SeedHit seed = findSeedCount(ctx, candidates);
        LiveHit live = liveCount(p, candidates);
        if (seed != null) {
            String actual = seed.count + unitOf(noun);
            ProbeResult r = spec.matches(seed.count) ? ProbeResult.confirmed(actual) : ProbeResult.refuted(actual);
            r.ev("file", seed.file, seed.line, "INSERT INTO " + seed.table,
                    "种子脚本里 INSERT INTO " + seed.table + " 共 " + seed.count + " 行；文档说“灌完后 N 条”应对照这里，而不是当前在线库");
            if (live != null) {
                r.ev("probe", null, null, "SELECT COUNT(*) FROM " + live.table + " -> " + live.count,
                        "当前在线库实际 " + live.count + " 行（可能已被后续操作修改，仅作参考）");
            }
            return r;
        }

        // 2) 仓库没有种子脚本时，才看在线库
        if (live != null) {
            String actual = live.count + unitOf(noun);
            ProbeResult r = spec.matches(live.count) ? ProbeResult.confirmed(actual) : ProbeResult.refuted(actual);
            r.ev("probe", null, null, "SELECT COUNT(*) FROM " + live.table + " -> " + live.count,
                    "在 " + live.url + " 执行计数，表 " + live.table + " 实际 " + live.count + " 行");
            return r;
        }
        if (p.dbUrl == null || p.dbUrl.isBlank()) {
            return ProbeResult.unsure("无可核数据源").ev("probe", null, null, null,
                    "仓库里没有可解析的 INSERT 种子脚本，项目也没有配置数据库连接，无法核对记录数");
        }
        return ProbeResult.unsure("未取到记录数").ev("probe", null, null, null,
                "仓库里没有可解析的 INSERT 种子脚本，连接 " + p.dbUrl.replaceAll("\\?.*$", "") + " 也没有取到表与行数");
    }

    private static final class SeedHit {
        String table;
        int count;
        String file;
        int line;
    }

    private static final class LiveHit {
        String table;
        int count;
        String url;
    }

    /** 在仓库的 .sql 文件里找 INSERT INTO 目标表，数种子行数（按元组计） */
    private static SeedHit findSeedCount(RepoContext ctx, List<String> candidates) {
        for (String f : ctx.files()) {
            if (!f.toLowerCase().endsWith(".sql")) continue;
            String text = ctx.read(f);
            if (text == null) continue;
            for (String cand : candidates) {
                Pattern start = Pattern.compile("(?is)INSERT\\s+INTO\\s+`?" + Pattern.quote(cand)
                        + "`?\\s*(?:\\([^)]*\\))?\\s*VALUES");
                Matcher m = start.matcher(text);
                int total = 0;
                int firstLine = -1;
                while (m.find()) {
                    int valuesStart = m.end();
                    int end = findStatementEnd(text, valuesStart);
                    total += countTuples(text, valuesStart, end);
                    if (firstLine < 0) firstLine = 1 + countLines(text, m.start());
                }
                if (total > 0) {
                    SeedHit h = new SeedHit();
                    h.table = cand;
                    h.count = total;
                    h.file = f;
                    h.line = firstLine;
                    return h;
                }
            }
        }
        return null;
    }

    /** 从 SQL 文本的 start 位置起找语句结束分号（跳过单引号字符串与 -- 行注释） */
    private static int findStatementEnd(String text, int start) {
        boolean quote = false;
        for (int i = start; i < text.length(); i++) {
            char ch = text.charAt(i);
            if (quote) {
                if (ch == '\'') {
                    if (i + 1 < text.length() && text.charAt(i + 1) == '\'') i++;
                    else quote = false;
                }
                continue;
            }
            if (ch == '\'') { quote = true; continue; }
            if (ch == '-' && i + 1 < text.length() && text.charAt(i + 1) == '-') {
                while (i < text.length() && text.charAt(i) != '\n') i++;
                continue;
            }
            if (ch == ';') return i;
        }
        return text.length();
    }

    /** 统计 VALUES 之后的顶层括号（元组）数量 */
    private static int countTuples(String text, int start, int end) {
        boolean quote = false;
        int depth = 0;
        int count = 0;
        for (int i = start; i < end; i++) {
            char ch = text.charAt(i);
            if (quote) {
                if (ch == '\'') {
                    if (i + 1 < end && text.charAt(i + 1) == '\'') i++;
                    else quote = false;
                }
                continue;
            }
            if (ch == '\'') { quote = true; continue; }
            if (ch == '-' && i + 1 < end && text.charAt(i + 1) == '-') {
                while (i < end && text.charAt(i) != '\n') i++;
                continue;
            }
            if (ch == '(') {
                if (depth == 0) count++;
                depth++;
            } else if (ch == ')' && depth > 0) {
                depth--;
            }
        }
        return count;
    }

    private static LiveHit liveCount(Project p, List<String> candidates) {
        if (p.dbUrl == null || p.dbUrl.isBlank()) return null;
        String url = p.dbUrl.trim();
        if (!url.toLowerCase().contains("allowpublickeyretrieval")) {
            url += (url.contains("?") ? "&" : "?") + "allowPublicKeyRetrieval=true&useSSL=false";
        }
        if (!url.toLowerCase().contains("servertimezone")) url += "&serverTimezone=Asia/Shanghai";
        try { Class.forName("com.mysql.cj.jdbc.Driver"); } catch (ClassNotFoundException ignored) { }
        try (Connection c = DriverManager.getConnection(url,
                p.dbUser == null ? "" : p.dbUser, p.dbPassword == null ? "" : p.dbPassword)) {
            Set<String> tables = new LinkedHashSet<>();
            try (Statement st = c.createStatement(); ResultSet rs = st.executeQuery("SHOW TABLES")) {
                while (rs.next()) tables.add(rs.getString(1));
            }
            String table = null;
            outer:
            for (String cand : candidates) {
                for (String t : tables) {
                    if (t.equalsIgnoreCase(cand)) { table = t; break outer; }
                }
            }
            if (table == null) return null;
            try (Statement st = c.createStatement(); ResultSet rs = st.executeQuery("SELECT COUNT(*) FROM `" + table + "`")) {
                rs.next();
                LiveHit h = new LiveHit();
                h.table = table;
                h.count = rs.getInt(1);
                h.url = url.replaceAll("\\?.*$", "");
                return h;
            }
        } catch (Exception e) {
            return null;
        }
    }

    private static String unitOf(String noun) {
        return switch (noun) {
            case "cat" -> " 只";
            case "event" -> " 条";
            case "volunteer" -> " 名";
            case "account" -> " 个";
            default -> " 条";
        };
    }

    // ------------------------------------------------------------ NPM_SCRIPT

    private static ProbeResult npmScript(RepoContext ctx, ClaimDraft d) {
        String name = d.expected;
        List<String> pkgs = new ArrayList<>();
        for (String f : ctx.files()) {
            String lf = f.toLowerCase();
            String base = lf.contains("/") ? lf.substring(lf.lastIndexOf('/') + 1) : lf;
            if (base.equals("package.json")) pkgs.add(f);
        }
        if (pkgs.isEmpty()) {
            return ProbeResult.unsure("无 package.json").ev("probe", null, null, null,
                    "仓库里没有 package.json，无法核对 npm 脚本");
        }
        for (String f : pkgs) {
            String text = ctx.read(f);
            if (text == null) continue;
            try {
                JsonObject o = JsonParser.parseString(text).getAsJsonObject();
                JsonObject scripts = o.getAsJsonObject("scripts");
                if (scripts != null && scripts.has(name)) {
                    String cmd = scripts.get(name).getAsString();
                    return ProbeResult.confirmed(cmd).ev("file", f, lineOf(text, "\"" + name + "\""),
                            "\"" + name + "\": \"" + cmd + "\"", "package.json scripts." + name);
                }
            } catch (Exception ignored) { }
        }
        ProbeResult r = ProbeResult.refuted("无此脚本");
        for (String f : pkgs) r.ev("file", f, null, null, "已检查的 package.json，scripts 里没有 " + name);
        return r;
    }

    // ------------------------------------------------------------------ ROLE

    private static ProbeResult roleExists(RepoContext ctx, ClaimDraft d) {
        String token = d.expected;
        Pattern p = Pattern.compile("(?<![A-Za-z0-9_])" + Pattern.quote(token) + "(?![A-Za-z0-9_])");
        int scanned = 0;
        for (String f : ctx.files()) {
            String lf = f.toLowerCase();
            if (lf.endsWith(".md") || lf.startsWith("docs/")) continue;
            boolean code = lf.endsWith(".java") || lf.endsWith(".ts") || lf.endsWith(".js") || lf.endsWith(".vue")
                    || lf.endsWith(".sql") || lf.endsWith(".py") || lf.endsWith(".xml")
                    || lf.endsWith(".properties") || lf.endsWith(".kt");
            if (!code) continue;
            String text = ctx.read(f, 200_000);
            if (text == null) continue;
            scanned++;
            String clean = stripComments(text, lf);
            Matcher m = p.matcher(clean);
            if (m.find()) {
                int ln = 1 + countLines(clean, m.start());
                return ProbeResult.confirmed("源码出现在 " + f + ":" + ln)
                        .ev("file", f, ln, lineText(text, ln), "角色标识 " + token + " 在源码（剔除注释）中作为独立词出现");
            }
        }
        return ProbeResult.refuted("源码中未出现").ev("probe", null, null, null,
                "扫描了 " + scanned + " 个源码文件（已剔除注释），没有找到独立词 " + token + "（大小写敏感）");
    }

    /** 把注释内容替换为空格（保留换行，行号不变）；字符串字面量保留（角色名常出现在常量/字面量里） */
    private static String stripComments(String text, String lf) {
        boolean javaLike = lf.endsWith(".java") || lf.endsWith(".ts") || lf.endsWith(".tsx") || lf.endsWith(".js")
                || lf.endsWith(".mjs") || lf.endsWith(".vue") || lf.endsWith(".kt");
        boolean sqlLike = lf.endsWith(".sql");
        boolean xmlLike = lf.endsWith(".xml");
        boolean propLike = lf.endsWith(".properties");
        if (!javaLike && !sqlLike && !xmlLike && !propLike) return text;
        int n = text.length();
        StringBuilder sb = new StringBuilder(n);
        int i = 0;
        while (i < n) {
            char c = text.charAt(i);
            if (javaLike && (c == '"' || c == '\'' || c == '`')) {
                char q = c;
                sb.append(c);
                i++;
                while (i < n) {
                    char d = text.charAt(i);
                    sb.append(d);
                    if (d == '\\' && i + 1 < n) { sb.append(text.charAt(i + 1)); i += 2; continue; }
                    i++;
                    if (d == q || d == '\n') break;
                }
                continue;
            }
            if (javaLike && c == '/' && i + 1 < n && text.charAt(i + 1) == '/') {
                while (i < n && text.charAt(i) != '\n') { sb.append(' '); i++; }
                continue;
            }
            if ((javaLike || sqlLike) && c == '/' && i + 1 < n && text.charAt(i + 1) == '*') {
                sb.append("  "); i += 2;
                while (i < n && !(text.charAt(i) == '*' && i + 1 < n && text.charAt(i + 1) == '/')) {
                    sb.append(text.charAt(i) == '\n' ? '\n' : ' '); i++;
                }
                if (i < n) { sb.append("  "); i += 2; }
                continue;
            }
            if (sqlLike && c == '-' && i + 1 < n && text.charAt(i + 1) == '-') {
                while (i < n && text.charAt(i) != '\n') { sb.append(' '); i++; }
                continue;
            }
            if (sqlLike && (c == '\'' || c == '"')) {
                char q = c;
                sb.append(c); i++;
                while (i < n) {
                    char d = text.charAt(i); sb.append(d);
                    if (d == '\\' && i + 1 < n) { sb.append(text.charAt(i + 1)); i += 2; continue; }
                    if (d == q) { break; }
                    if (d == '\n') break;
                    i++;
                }
                if (i < n) i++;
                continue;
            }
            if (xmlLike && c == '<' && i + 3 < n && text.startsWith("<!--", i)) {
                while (i < n && !text.startsWith("-->", i)) {
                    sb.append(text.charAt(i) == '\n' ? '\n' : ' '); i++;
                }
                if (i < n) { sb.append("   "); i += 3; }
                continue;
            }
            if (propLike && (i == 0 || text.charAt(i - 1) == '\n') && (c == '#' || c == '!')) {
                while (i < n && text.charAt(i) != '\n') { sb.append(' '); i++; }
                continue;
            }
            sb.append(c);
            i++;
        }
        return sb.toString();
    }

    // ------------------------------------------------------------------ TECH

    private static ProbeResult tech(RepoContext ctx, ClaimDraft d) {
        String[] parts = d.expected.trim().split("\\s+", 2);
        String key = parts[0];
        String claimedVer = parts.length > 1 ? parts[1].trim() : null;
        Map<String, String> pkgDeps = new LinkedHashMap<>();
        List<String> pkgFiles = new ArrayList<>();
        List<String> pomFiles = new ArrayList<>();
        List<String> pyFiles = new ArrayList<>();
        for (String f : ctx.files()) {
            String lf = f.toLowerCase();
            String base = lf.contains("/") ? lf.substring(lf.lastIndexOf('/') + 1) : lf;
            if (base.equals("package.json")) pkgFiles.add(f);
            else if (base.equals("pom.xml")) pomFiles.add(f);
            else if (base.equals("requirements.txt") || base.equals("pyproject.toml")) pyFiles.add(f);
        }
        for (String f : pkgFiles) {
            String text = ctx.read(f);
            if (text == null) continue;
            try {
                JsonObject o = JsonParser.parseString(text).getAsJsonObject();
                for (String sect : new String[]{"dependencies", "devDependencies"}) {
                    JsonObject deps = o.getAsJsonObject(sect);
                    if (deps == null) continue;
                    for (Map.Entry<String, JsonElement> e : deps.entrySet()) {
                        pkgDeps.putIfAbsent(e.getKey().toLowerCase(), e.getValue().getAsString() + "@" + f);
                    }
                }
            } catch (Exception ignored) { }
        }
        String pomFile = null;
        StringBuilder pomBuf = new StringBuilder();
        for (String f : pomFiles) {
            String text = ctx.read(f);
            if (text == null) continue;
            if (pomFile == null) pomFile = f;
            pomBuf.append('\n').append(text);
        }
        String pom = pomBuf.toString();
        StringBuilder pyBuf = new StringBuilder();
        for (String f : pyFiles) {
            String t = ctx.read(f);
            if (t != null) pyBuf.append('\n').append(t);
        }
        String py = pyBuf.toString();

        switch (key) {
            case "vue":
            case "element-plus":
            case "echarts":
            case "pinia":
            case "vite":
            case "typescript":
            case "electron":
                return pkgDep(key, pkgDeps, pkgFiles, claimedVer);
            case "gson":
                return pomDep(pom, pomFile, "gson", "Gson", claimedVer);
            case "mysql":
                return pomDep(pom, pomFile, "mysql", "mysql-connector-j", claimedVer);
            case "servlet":
                return pomDep(pom, pomFile, "jakarta.servlet", "jakarta.servlet-api", claimedVer);
            case "tomcat":
                if (pomFile == null) {
                    return ProbeResult.unsure("无 pom.xml").ev("probe", null, null, null,
                            "仓库里没有 pom.xml，无法从依赖判断 Tomcat 版本");
                }
                if (pom.toLowerCase().contains("jakarta.servlet")) {
                    if (claimedVer != null) {
                        String major = majorOf(claimedVer);
                        try {
                            if (major != null && Integer.parseInt(major) < 10) {
                                return ProbeResult.refuted("jakarta.servlet 需 Tomcat 10+")
                                        .ev("file", pomFile, lineOf(pom, "jakarta.servlet"), "jakarta.servlet",
                                                "文档声称 Tomcat " + claimedVer + "，但 pom 依赖 jakarta.servlet（Servlet 6，需 Tomcat 10+）");
                            }
                        } catch (Exception ignored) { }
                    }
                    return ProbeResult.confirmed("需 Tomcat 10+（11 兼容）")
                            .ev("file", pomFile, lineOf(pom, "jakarta.servlet"), "jakarta.servlet",
                                    "pom 依赖 jakarta.servlet-api，属 Servlet 6 / Tomcat 10+ 系列");
                }
                return ProbeResult.refuted("未见 jakarta.servlet 依赖");
            case "maven":
                if (pomFile != null) return ProbeResult.confirmed("pom.xml").ev("file", pomFile, null, null, "存在 Maven 构建文件");
                return ProbeResult.refuted("无 pom.xml");
            case "spring-boot":
                return pomDep(pom, pomFile, "spring-boot", "spring-boot", claimedVer);
            case "mybatis-plus":
                return pomDep(pom, pomFile, "mybatis-plus", "mybatis-plus", claimedVer);
            case "fastapi":
                if (py.toLowerCase().contains("fastapi")) return ProbeResult.confirmed("requirements/pyproject 含 fastapi").ev("probe", null, null, null, "Python 依赖清单里声明了 fastapi");
                if (py.isEmpty() && pkgDeps.isEmpty() && pomFiles.isEmpty()) return ProbeResult.unsure("无依赖清单");
                return ProbeResult.refuted("依赖清单中未见 fastapi");
            case "sqlite":
                if (pom.toLowerCase().contains("sqlite") || py.toLowerCase().contains("sqlite")
                        || pkgDeps.containsKey("sqlite3") || pkgDeps.containsKey("better-sqlite3")) {
                    return ProbeResult.confirmed("依赖中发现 sqlite").ev("probe", null, null, null, "依赖清单中出现 sqlite");
                }
                return ProbeResult.refuted("依赖清单中未见 sqlite");
            case "redis":
                if (pom.toLowerCase().contains("redis") || py.toLowerCase().contains("redis")
                        || pkgDeps.containsKey("redis") || pkgDeps.containsKey("ioredis")) {
                    return ProbeResult.confirmed("依赖中发现 redis").ev("probe", null, null, null, "依赖清单中出现 redis");
                }
                return ProbeResult.refuted("依赖清单中未见 redis");
            case "docker":
                for (String f : ctx.files()) {
                    int ix = f.lastIndexOf('/');
                    String base = ix >= 0 ? f.substring(ix + 1) : f;
                    if (base.equalsIgnoreCase("Dockerfile") || base.toLowerCase().startsWith("docker-compose")) {
                        return ProbeResult.confirmed("存在 " + f).ev("file", f, null, null, "Docker 配置");
                    }
                }
                return ProbeResult.refuted("无 Dockerfile");
            default:
                return ProbeResult.unsure("未知技术名词：" + key);
        }
    }

    private static ProbeResult pkgDep(String dep, Map<String, String> pkgDeps, List<String> pkgFiles, String claimedVer) {
        if (pkgFiles.isEmpty()) {
            return ProbeResult.unsure("无 package.json").ev("probe", null, null, null, "仓库里没有 package.json，无法核对前端依赖");
        }
        String v = pkgDeps.get(dep);
        if (v != null) {
            int at = v.lastIndexOf('@');
            String ver = at > 0 ? v.substring(0, at) : v;
            String file = at > 0 ? v.substring(at + 1) : pkgFiles.get(0);
            if (claimedVer != null) {
                String cm = majorOf(claimedVer);
                String am = majorOf(ver);
                if (cm != null && am != null && !cm.equals(am)) {
                    return ProbeResult.refuted(ver).ev("file", file, null, null,
                            "文档声称 " + dep + " 主版本 " + claimedVer + "，package.json 声明 " + dep + " = " + ver + "（主版本不符）");
                }
            }
            return ProbeResult.confirmed(ver).ev("file", file, null, null,
                    "package.json 声明依赖 " + dep + " = " + ver + (claimedVer != null ? "（文档声称主版本 " + claimedVer + "）" : ""));
        }
        return ProbeResult.refuted("未声明").ev("probe", null, null, null, "package.json 的 dependencies / devDependencies 里没有 " + dep);
    }

    private static ProbeResult pomDep(String pom, String pomFile, String needle, String label, String claimedVer) {
        if (pomFile == null) {
            return ProbeResult.unsure("无 pom.xml").ev("probe", null, null, null, "仓库里没有 pom.xml，无法核对 Maven 依赖");
        }
        int idx = pom.toLowerCase().indexOf(needle.toLowerCase());
        if (idx >= 0) {
            int ln = 1 + countLines(pom, idx);
            String v = pomVersion(pom, idx);
            String actual = v != null ? v : label;
            if (claimedVer != null && v != null) {
                String cm = majorOf(claimedVer);
                String am = majorOf(v);
                if (cm != null && am != null && !cm.equals(am)) {
                    return ProbeResult.refuted(actual).ev("file", pomFile, ln, lineText(pom, ln),
                            "文档声称 " + needle + " 主版本 " + claimedVer + "，pom 里的依赖版本是 " + v + "（主版本不符）");
                }
            }
            return ProbeResult.confirmed(actual).ev("file", pomFile, ln, lineText(pom, ln),
                    "pom.xml 中出现 " + needle + (v != null ? "，版本 " + v : ""));
        }
        return ProbeResult.refuted("未声明").ev("probe", null, null, null, "pom.xml 里没有 " + needle);
    }

    /** 从命中位置往后找最近的 <version>…</version> */
    private static String pomVersion(String pom, int idx) {
        int end = Math.min(pom.length(), idx + 500);
        Matcher m = Pattern.compile("<version>\\s*([^<\\s]+)\\s*</version>").matcher(pom.substring(idx, end));
        return m.find() ? m.group(1) : null;
    }

    /** 取版本串的主版本号（第一个数字段）；取不到返回 null */
    private static String majorOf(String v) {
        if (v == null) return null;
        Matcher m = Pattern.compile("(\\d+)").matcher(v);
        return m.find() ? m.group(1) : null;
    }

    // ------------------------------------------------------------ GITIGNORE

    /** 密钥类文件名（看名字不看内容）：.env* / id_rsa / *.pem / *.key / .npmrc 等 */
    private static final Pattern SECRET_FILE = Pattern.compile(
            "(?i)(\\.env(\\.[a-z0-9_-]+)?|\\.npmrc|\\.pypirc|\\.netrc|id_rsa|id_ed25519|id_dsa|.+\\.(pem|key|p12|pfx|jks|keystore|ppk|kdbx))");

    /**
     * 「x 已被 .gitignore 忽略」 → 读 .gitignore 看规则是否真的能覆盖 x；
     * 「密钥不入库」 → 扫工作区里的密钥类文件名，看是否都被 .gitignore 盖住。
     */
    private static ProbeResult gitIgnoreProbe(RepoContext ctx, ClaimDraft d) {
        if ("secrets".equalsIgnoreCase(d.expected)) {
            return secretsProbe(ctx);
        }
        String name = d.expected.replace('\\', '/');
        String text = ctx.read(".gitignore", 200_000);
        if (text == null) {
            return ProbeResult.refuted("无 .gitignore").ev("probe", null, null, null,
                    "仓库里没有 .gitignore 文件，" + name + " 不可能被它忽略");
        }
        if (!ignoredByName(ctx, name)) {
            return ProbeResult.refuted("未被忽略").ev("probe", null, null, null,
                    ".gitignore 里没有能覆盖 " + name + " 的规则（声明说它已被忽略）");
        }
        ProbeResult r = ProbeResult.confirmed("已被 .gitignore 忽略");
        r.ev("probe", null, null, null, ".gitignore 里的规则能覆盖 " + name);
        String hit = findFile(ctx, name);
        if (hit != null) {
            r.ev("file", hit, null, null, "该文件存在于工作区，但已被 .gitignore 忽略，不会被提交");
        }
        return r;
    }

    private static String findFile(RepoContext ctx, String name) {
        String needle = "/" + name.toLowerCase();
        for (String f : ctx.files()) {
            String lf = f.toLowerCase();
            if (lf.equals(name.toLowerCase()) || lf.endsWith(needle)) return f;
        }
        return null;
    }

    private static ProbeResult secretsProbe(RepoContext ctx) {
        String text = ctx.read(".gitignore", 200_000);
        List<String> found = new ArrayList<>();
        List<String> leaked = new ArrayList<>();
        for (String f : ctx.files()) {
            String lf = f.toLowerCase();
            if (lf.endsWith(".example") || lf.endsWith(".sample") || lf.endsWith(".template")) continue;
            String base = lf.contains("/") ? lf.substring(lf.lastIndexOf('/') + 1) : lf;
            if (!SECRET_FILE.matcher(base).matches()) continue;
            found.add(f);
            if (!ignoredByName(ctx, f)) leaked.add(f);
        }
        if (leaked.isEmpty()) {
            ProbeResult r = ProbeResult.confirmed(found.isEmpty() ? "工作区未发现密钥类文件" : "发现的密钥类文件均被忽略");
            r.ev("probe", null, null, null, text == null
                    ? "仓库没有 .gitignore，但工作区里也没有 .env / id_rsa / *.pem 这类密钥文件"
                    : "在仓库工作区扫了一遍密钥类文件名，没有发现未受 .gitignore 保护的");
            for (String f : found) r.ev("file", f, null, null, "密钥类文件（已被 .gitignore 忽略，不会入库）");
            return r;
        }
        ProbeResult r = ProbeResult.refuted("发现未忽略的密钥类文件");
        r.ev("probe", null, null, null, "声明说密钥不入库，但下面这些密钥类文件存在且 .gitignore 没有覆盖它");
        for (String f : leaked) r.ev("file", f, null, null, "密钥类文件且未被 .gitignore 忽略");
        return r;
    }

    /** 按名字（含裸文件名 / 目录名）判断是否被 .gitignore 忽略：顺序生效，! 反选 */
    private static boolean ignoredByName(RepoContext ctx, String relPath) {
        String text = ctx.read(".gitignore", 200_000);
        if (text == null) return false;
        String path = relPath.toLowerCase().replace('\\', '/');
        while (path.startsWith("./")) path = path.substring(2);
        while (path.endsWith("/")) path = path.substring(0, path.length() - 1);
        boolean hasSlash = path.contains("/");
        boolean ignored = false;
        for (String ln : text.split("\\r?\\n")) {
            String p = ln.trim();
            if (p.isEmpty() || p.startsWith("#")) continue;
            boolean neg = p.startsWith("!");
            if (neg) p = p.substring(1).trim();
            if (p.isEmpty()) continue;
            if (p.endsWith("/")) p = p.substring(0, p.length() - 1);
            if (p.startsWith("/")) p = p.substring(1);
            p = p.toLowerCase();
            if (p.isEmpty()) continue;
            Pattern rx = glob(p);
            String ruleBase = p.contains("/") ? p.substring(p.lastIndexOf('/') + 1) : p;
            boolean hit;
            if (hasSlash) {
                hit = rx.matcher(path).matches() || path.startsWith(p + "/") || path.contains("/" + p + "/")
                        || (p.contains("/") && path.endsWith("/" + p));
            } else {
                hit = rx.matcher(path).matches() || (p.contains("/") && ruleBase.equals(path));
            }
            if (hit) ignored = !neg;
        }
        return ignored;
    }

    // ------------------------------------------------------------------ TREE

    private static ProbeResult treePath(RepoContext ctx, ClaimDraft d) {
        String rel = d.expected.replace('\\', '/');
        boolean dir = rel.endsWith("/");
        while (rel.endsWith("/")) rel = rel.substring(0, rel.length() - 1);
        if (rel.isEmpty() || rel.contains("..") || rel.startsWith("/")) {
            return ProbeResult.unsure("路径不可核").ev("probe", null, null, null, "目录树路径不可用：" + d.expected);
        }
        java.nio.file.Path p = ctx.root.resolve(rel);
        boolean ok = dir ? Files.isDirectory(p) : Files.isRegularFile(p);
        if (ok) {
            return ProbeResult.confirmed("存在")
                    .ev("probe", null, null, null, "目录树清单条目（├── / └── 缩进还原）" + d.expected + " 在仓库中存在");
        }
        return ProbeResult.refuted("不存在")
                .ev("probe", null, null, null, "按目录树缩进还原出完整相对路径 " + rel + "（" + (dir ? "目录" : "文件") + "），仓库里找不到");
    }

    // -------------------------------------------------------------- CONFLICT

    private static ProbeResult conflictProbe(ClaimDraft d) {
        return ProbeResult.unsure("文档内矛盾").ev("probe", null, null, null,
                "同一 claim_key 在文档里出现多个不一致的声称值：" + d.expected + "；无法判断哪一处为准，需人工裁决");
    }

    // ----------------------------------------------------------------- utils

    private static int parseInt(String s, int def) {
        try { return Integer.parseInt(s.trim()); } catch (Exception e) { return def; }
    }

    private static int countLines(String s, int endIndex) {
        int n = 0;
        int end = Math.min(endIndex, s.length());
        for (int i = 0; i < end; i++) if (s.charAt(i) == '\n') n++;
        return n;
    }

    private static int lineOf(String text, String needle) {
        int idx = text.indexOf(needle);
        return idx < 0 ? 1 : 1 + countLines(text, idx);
    }

    private static String lineText(String text, int line) {
        String[] ls = text.split("\r?\n", -1);
        if (line < 1 || line > ls.length) return "";
        String s = ls[line - 1].trim();
        return s.length() > 200 ? s.substring(0, 200) : s;
    }
}

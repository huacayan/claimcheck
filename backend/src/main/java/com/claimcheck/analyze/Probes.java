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

    /** 被仓库 .gitignore 忽略的文件本来就不入库：找不到时不能判「文档有误」 */
    private static boolean gitIgnored(RepoContext ctx, String relPath) {
        String text = ctx.read(".gitignore", 200_000);
        if (text == null) return false;
        String path = relPath.toLowerCase();
        String base = path.contains("/") ? path.substring(path.lastIndexOf('/') + 1) : path;
        for (String ln : text.split("\r?\n")) {
            String p = ln.trim();
            if (p.isEmpty() || p.startsWith("#") || p.startsWith("!")) continue;
            if (p.endsWith("/")) p = p.substring(0, p.length() - 1);
            p = p.toLowerCase();
            if (p.isEmpty()) continue;
            Pattern rx = glob(p);
            if (p.contains("/")) {
                if (rx.matcher(path).matches() || path.endsWith("/" + p)) return true;
            } else if (rx.matcher(base).matches()) {
                return true;
            }
        }
        return false;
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
        int expected = parseInt(d.expected, -1);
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
        String actual = jars.size() + " 个";
        ProbeResult r = jars.size() == expected ? ProbeResult.confirmed(actual) : ProbeResult.refuted(actual);
        r.ev("probe", null, null, null, "在 lib 目录下数到 " + jars.size() + " 个 jar，合计约 " + (bytes / 1024 / 1024) + " MB");
        for (int i = 0; i < Math.min(3, jars.size()); i++) r.ev("file", jars.get(i), null, null, "jar 文件");
        return r;
    }

    // ----------------------------------------------------------- TABLE_COUNT

    private static ProbeResult tableCount(RepoContext ctx, ClaimDraft d) {
        int expected = parseInt(d.expected, -1);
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
        ProbeResult r = count == expected ? ProbeResult.confirmed(actual) : ProbeResult.refuted(actual);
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
        int expected = parseInt(d.expected, -1);
        List<String> specs = new ArrayList<>();
        for (String f : ctx.files()) {
            String lf = f.toLowerCase();
            if ((lf.contains("openapi") || lf.contains("swagger"))
                    && (lf.endsWith(".json") || lf.endsWith(".yaml") || lf.endsWith(".yml"))) {
                specs.add(f);
            }
        }
        if (specs.isEmpty()) {
            return ProbeResult.unsure("无法自动核验").ev("probe", null, null, null,
                    "仓库中没有 OpenAPI/Swagger 规格文件；文档里的接口清单是自然语言表格，无法作为机器可读契约核对数量");
        }
        String spec = specs.get(0);
        String text = ctx.read(spec);
        if (text == null) {
            return ProbeResult.unsure("规格文件读不到").ev("probe", null, null, null, "读取 " + spec + " 失败");
        }
        int count = 0;
        if (spec.toLowerCase().endsWith(".json")) {
            Matcher m = Pattern.compile("(?i)\"(get|post|put|delete|patch|head|options)\"\\s*:\\s*\\{").matcher(text);
            while (m.find()) count++;
        } else {
            Matcher m = Pattern.compile("(?m)^\\s+(get|post|put|delete|patch|head|options)\\s*:\\s*$").matcher(text);
            while (m.find()) count++;
        }
        String actual = count + " 个";
        ProbeResult r = count == expected ? ProbeResult.confirmed(actual) : ProbeResult.refuted(actual);
        r.ev("file", spec, null, null, "统计 OpenAPI paths 下的 HTTP 方法数：" + count);
        return r;
    }

    // ------------------------------------------------------------- DATA_COUNT

    private static ProbeResult dataCount(RepoContext ctx, Project p, ClaimDraft d) {
        int expected = parseInt(d.expected, -1);
        String noun = d.claimKey.substring("DATA_COUNT:".length());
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
            ProbeResult r = seed.count == expected ? ProbeResult.confirmed(actual) : ProbeResult.refuted(actual);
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
            ProbeResult r = live.count == expected ? ProbeResult.confirmed(actual) : ProbeResult.refuted(actual);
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
            Matcher m = p.matcher(text);
            if (m.find()) {
                int ln = 1 + countLines(text, m.start());
                return ProbeResult.confirmed("源码出现在 " + f + ":" + ln)
                        .ev("file", f, ln, lineText(text, ln), "角色标识 " + token + " 在源码中作为独立词出现");
            }
        }
        return ProbeResult.refuted("源码中未出现").ev("probe", null, null, null,
                "扫描了 " + scanned + " 个源码文件，没有找到独立词 " + token + "（大小写敏感）");
    }

    // ------------------------------------------------------------------ TECH

    private static ProbeResult tech(RepoContext ctx, ClaimDraft d) {
        String key = d.expected;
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
                return pkgDep(key, pkgDeps, pkgFiles);
            case "gson":
                return pomDep(pom, pomFile, "gson", "Gson");
            case "mysql":
                return pomDep(pom.toLowerCase(), pomFile, "mysql", "mysql-connector-j");
            case "servlet":
                return pomDep(pom.toLowerCase(), pomFile, "jakarta.servlet", "jakarta.servlet-api");
            case "tomcat":
                if (pomFile == null) {
                    return ProbeResult.unsure("无 pom.xml").ev("probe", null, null, null,
                            "仓库里没有 pom.xml，无法从依赖判断 Tomcat 版本");
                }
                if (pom.toLowerCase().contains("jakarta.servlet")) {
                    return ProbeResult.confirmed("需 Tomcat 10+（11 兼容）")
                            .ev("file", pomFile, lineOf(pom, "jakarta.servlet"), "jakarta.servlet",
                                    "pom 依赖 jakarta.servlet-api，属 Servlet 6 / Tomcat 10+ 系列");
                }
                return ProbeResult.refuted("未见 jakarta.servlet 依赖");
            case "maven":
                if (pomFile != null) return ProbeResult.confirmed("pom.xml").ev("file", pomFile, null, null, "存在 Maven 构建文件");
                return ProbeResult.refuted("无 pom.xml");
            case "spring-boot":
                return pomDep(pom, pomFile, "spring-boot", "spring-boot");
            case "mybatis-plus":
                return pomDep(pom, pomFile, "mybatis-plus", "mybatis-plus");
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

    private static ProbeResult pkgDep(String dep, Map<String, String> pkgDeps, List<String> pkgFiles) {
        if (pkgFiles.isEmpty()) {
            return ProbeResult.unsure("无 package.json").ev("probe", null, null, null, "仓库里没有 package.json，无法核对前端依赖");
        }
        String v = pkgDeps.get(dep);
        if (v != null) {
            int at = v.lastIndexOf('@');
            String ver = at > 0 ? v.substring(0, at) : v;
            String file = at > 0 ? v.substring(at + 1) : pkgFiles.get(0);
            return ProbeResult.confirmed(ver).ev("file", file, null, null, "package.json 声明依赖 " + dep + " = " + ver);
        }
        return ProbeResult.refuted("未声明").ev("probe", null, null, null, "package.json 的 dependencies / devDependencies 里没有 " + dep);
    }

    private static ProbeResult pomDep(String pom, String pomFile, String needle, String label) {
        if (pomFile == null) {
            return ProbeResult.unsure("无 pom.xml").ev("probe", null, null, null, "仓库里没有 pom.xml，无法核对 Maven 依赖");
        }
        int idx = pom.toLowerCase().indexOf(needle.toLowerCase());
        if (idx >= 0) {
            int ln = 1 + countLines(pom, idx);
            return ProbeResult.confirmed(label).ev("file", pomFile, ln, lineText(pom, ln), "pom.xml 中出现 " + needle);
        }
        return ProbeResult.refuted("未声明").ev("probe", null, null, null, "pom.xml 里没有 " + needle);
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

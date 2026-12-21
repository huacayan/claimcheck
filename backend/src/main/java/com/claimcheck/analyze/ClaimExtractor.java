package com.claimcheck.analyze;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 从文档（Markdown）中抽取「可验证的声明」。
 * 只覆盖 8 类句式/词表，宁可漏抽不可乱抽：抽出来的每条都要有确定性的核验探针。
 *
 * 规则编号：
 *   FILE            提到的文件名/路径（.bat/.sql/.json/...）是否真实存在
 *   JAR_COUNT       "N 个 jar"
 *   TABLE_COUNT     "N 张（数据）表"
 *   ENDPOINT_COUNT  "N 个接口 / API"
 *   DATA_COUNT      "N 只猫 / N 条事件 / N 名志愿者 / N 个账号"
 *   NPM_SCRIPT      "npm run xxx" 脚本是否存在
 *   ROLE            角色标识（ADMIN / ZONE_ADMIN / VOLUNTEER ...）是否在源码里出现
 *   TECH            "Vue 3 / Element Plus / MySQL / Gson ..." 依赖是否在 package.json / pom.xml 等清单里
 */
public final class ClaimExtractor {

    private ClaimExtractor() { }

    private static final Pattern FILE_P = Pattern.compile(
            "([A-Za-z0-9_\\-./\\\\]+\\.(?:example|template|sample|bat|cmd|sh|ps1|exe|sql|json|properties|xml|ya?ml|md|txt|mjs|cjs|js|ts|tsx|vue|java|html|css|png|jpg|jpeg|ico|jar|war))(?![A-Za-z0-9_])",
            Pattern.CASE_INSENSITIVE);
    private static final Pattern JAR_P = Pattern.compile("(?i)(\\d+)\\s*(?:个|份)?\\s*jar");
    private static final Pattern TABLE_P = Pattern.compile("(\\d+)\\s*张\\s*(?:数据)?表");
    private static final Pattern ENDPOINT_P = Pattern.compile("(?i)(\\d+)\\s*(?:个|条)?\\s*(?:后端)?\\s*(?:API\\s*接口|API|接口)");
    private static final Pattern DATA_P = Pattern.compile("(\\d+)\\s*(?:只|条|名|位|个)\\s*(猫咪|猫|救助事件|事件|志愿者|账号|用户)");
    private static final Pattern NPM_P = Pattern.compile("npm run\\s+([A-Za-z0-9:_\\-]+)");
    private static final Pattern ROLE_P = Pattern.compile("\\b([A-Z][A-Z0-9]*(?:_[A-Z0-9]+)+|[A-Z]{3,})\\b");

    private static final Set<String> ROLE_HINTS = Set.of(
            "ADMIN", "USER", "GUEST", "VOLUNTEER", "TEACHER", "STUDENT", "MANAGER",
            "ROOT", "OPERATOR", "AUDITOR", "OWNER", "MEMBER", "EDITOR", "VIEWER");

    private static final Set<String> ROLE_STOP = Set.of(
            "API", "HTTP", "HTTPS", "GET", "POST", "PUT", "DELETE", "PATCH",
            "JSON", "SQL", "JDBC", "MYSQL", "HTML", "CSS", "URL", "URI", "UI", "UX", "ID",
            "CSV", "PDF", "XML", "JWT", "SSE", "CRUD", "REST", "SDK", "CLI", "JVM", "JDK", "IDE",
            "NPM", "TOMCAT", "MAVEN", "WAR", "JAR", "TNR", "README", "TODO", "FIXME", "OK",
            "UTF", "ASCII", "DOM", "SPA", "MVP", "ER", "CDN", "DNS", "TCP", "IP", "TLS", "SSL",
            "LINUX", "WINDOWS", "PR", "CI", "CD", "QA");

    /** 技术名词 → 在文档里的识别正则（只用于抽取，核验探针在 Probes 里） */
    private static final Map<String, Pattern> TECH = new LinkedHashMap<>();
    static {
        TECH.put("vue", Pattern.compile("(?i)\\bvue\\s*3\\b|\\bvue3\\b"));
        TECH.put("element-plus", Pattern.compile("(?i)element\\s*plus"));
        TECH.put("echarts", Pattern.compile("(?i)echarts"));
        TECH.put("pinia", Pattern.compile("(?i)pinia"));
        TECH.put("vite", Pattern.compile("(?i)\\bvite\\b"));
        TECH.put("typescript", Pattern.compile("(?i)typescript"));
        TECH.put("electron", Pattern.compile("(?i)electron"));
        TECH.put("mysql", Pattern.compile("(?i)mysql"));
        TECH.put("maven", Pattern.compile("(?i)maven"));
        TECH.put("tomcat", Pattern.compile("(?i)tomcat"));
        TECH.put("gson", Pattern.compile("(?i)gson"));
        TECH.put("servlet", Pattern.compile("(?i)jakarta\\s*servlet|servlet\\s*6"));
        TECH.put("spring-boot", Pattern.compile("(?i)spring\\s*boot"));
        TECH.put("mybatis-plus", Pattern.compile("(?i)mybatis-?plus"));
        TECH.put("fastapi", Pattern.compile("(?i)fastapi"));
        TECH.put("sqlite", Pattern.compile("(?i)sqlite"));
        TECH.put("redis", Pattern.compile("(?i)redis"));
        TECH.put("docker", Pattern.compile("(?i)\\bdocker\\b"));
    }

    /** 外部工具自带文件名（Tomcat 的 startup.bat 等），不在被核验仓库里 */
    private static final Set<String> EXTERNAL_FILES = Set.of(
            "startup.bat", "shutdown.bat", "catalina.bat", "catalina.sh", "setenv.bat", "setenv.sh");

    private static final int MAX_CLAIMS = 120;
    private static final int MAX_LINE_CHARS = 400;

    /** 行内豁免标记：整行不抽取。区段豁免：两者之间不抽取。 */
    private static final String IGNORE_LINE = "claimcheck:ignore-line";
    private static final String IGNORE_START = "claimcheck:ignore-start";
    private static final String IGNORE_END = "claimcheck:ignore-end";

    /** 引号里的内容是被引用/举例的说法（如「607 个 jar」），不是本仓库的声明 */
    private static final Pattern QUOTE_SPAN = Pattern.compile("「[^「」]*」|『[^『』]*』|“[^“”]*”");

    public static List<ClaimDraft> extract(String text) {
        List<ClaimDraft> out = new ArrayList<>();
        if (text == null || text.isEmpty()) return out;

        String[] lines = text.split("\r?\n", -1);
        Set<String> seen = new HashSet<>();
        Map<String, Integer> cap = new HashMap<>();
        boolean ignoring = false;

        for (int i = 0; i < lines.length && out.size() < MAX_CLAIMS; i++) {
            String raw = lines[i];
            if (raw == null || raw.isBlank()) continue;
            if (raw.contains(IGNORE_START)) { ignoring = true; continue; }
            if (raw.contains(IGNORE_END)) { ignoring = false; continue; }
            if (ignoring || raw.contains(IGNORE_LINE)) continue;
            String line = raw.length() > MAX_LINE_CHARS ? raw.substring(0, MAX_LINE_CHARS) : raw;
            String text400 = line.trim();
            int lineNo = i + 1;
            String scan = maskQuotes(line);

            // ---- FILE：文档提到的文件名 / 路径 ----
            Matcher mf = FILE_P.matcher(scan);
            while (mf.find()) {
                String tok = mf.group(1);
                if (tok.length() > 120) continue;
                if (isInsideUrl(scan, mf.start())) continue;
                if (tok.startsWith("/") || tok.startsWith("\\") || tok.contains("..")) continue;
                String norm = tok.replace('\\', '/');
                while (norm.startsWith("./")) norm = norm.substring(2);
                if (norm.isEmpty()) continue;
                if (EXTERNAL_FILES.contains(norm.toLowerCase())) continue;
                if (isBuildOutputPath(norm)) continue;
                String key = "FILE:" + norm.toLowerCase();
                if (!seen.add(key)) continue;
                if (!tryCap(cap, "FILE", 25)) continue;
                out.add(new ClaimDraft("FILE", key, text400, lineNo, norm));
            }

            // ---- JAR_COUNT ----
            Matcher m = JAR_P.matcher(scan);
            if (m.find() && seen.add("JAR_COUNT") && tryCap(cap, "JAR_COUNT", 3)) {
                out.add(new ClaimDraft("JAR_COUNT", "JAR_COUNT", text400, lineNo, m.group(1)));
            }

            // ---- TABLE_COUNT ----
            m = TABLE_P.matcher(scan);
            if (m.find() && seen.add("TABLE_COUNT") && tryCap(cap, "TABLE_COUNT", 3)) {
                out.add(new ClaimDraft("TABLE_COUNT", "TABLE_COUNT", text400, lineNo, m.group(1)));
            }

            // ---- ENDPOINT_COUNT ----
            m = ENDPOINT_P.matcher(scan);
            if (m.find() && seen.add("ENDPOINT_COUNT") && tryCap(cap, "ENDPOINT_COUNT", 3)) {
                out.add(new ClaimDraft("ENDPOINT_COUNT", "ENDPOINT_COUNT", text400, lineNo, m.group(1)));
            }

            // ---- DATA_COUNT ----
            m = DATA_P.matcher(scan);
            while (m.find()) {
                String noun = nounKey(m.group(2));
                if (noun == null) continue;
                String key = "DATA_COUNT:" + noun;
                if (!seen.add(key)) continue;
                if (!tryCap(cap, "DATA_COUNT", 6)) continue;
                out.add(new ClaimDraft("DATA_COUNT", key, text400, lineNo, m.group(1)));
            }

            // ---- NPM_SCRIPT ----
            m = NPM_P.matcher(scan);
            while (m.find()) {
                String name = m.group(1);
                String key = "NPM_SCRIPT:" + name;
                if (!seen.add(key)) continue;
                if (!tryCap(cap, "NPM_SCRIPT", 8)) continue;
                out.add(new ClaimDraft("NPM_SCRIPT", key, text400, lineNo, name));
            }

            // ---- ROLE ----
            m = ROLE_P.matcher(scan);
            while (m.find()) {
                String t = m.group(1);
                if (ROLE_STOP.contains(t)) continue;
                boolean isRole = ROLE_HINTS.contains(t)
                        || t.endsWith("_ADMIN") || t.endsWith("_USER")
                        || t.endsWith("_MANAGER") || t.endsWith("_VOLUNTEER");
                if (!isRole) continue;
                String key = "ROLE:" + t;
                if (!seen.add(key)) continue;
                if (!tryCap(cap, "ROLE", 8)) continue;
                out.add(new ClaimDraft("ROLE", key, text400, lineNo, t));
            }

            // ---- TECH ----
            for (Map.Entry<String, Pattern> e : TECH.entrySet()) {
                String key = "TECH:" + e.getKey();
                if (seen.contains(key)) continue;
                if (e.getValue().matcher(scan).find() && tryCap(cap, "TECH", 14)) {
                    seen.add(key);
                    out.add(new ClaimDraft("TECH", key, text400, lineNo, e.getKey()));
                }
            }
        }
        return out;
    }

    /** 把「」『』“”引号内的内容替换为空格（长度不变），引用的说法不算声明 */
    private static String maskQuotes(String s) {
        Matcher m = QUOTE_SPAN.matcher(s);
        if (!m.find()) return s;
        StringBuilder sb = new StringBuilder(s.length());
        int last = 0;
        do {
            sb.append(s, last, m.start());
            for (int k = m.start(); k < m.end(); k++) sb.append(' ');
            last = m.end();
        } while (m.find());
        sb.append(s, last, s.length());
        return sb.toString();
    }

    /** 匹配到的文件名是不是夹在 http(s)://... 的 URL 里 */
    private static boolean isInsideUrl(String line, int start) {
        int k = start - 1;
        int limit = Math.max(0, start - 140);
        while (k >= limit && !Character.isWhitespace(line.charAt(k))) k--;
        String tokenPart = line.substring(k + 1, start);
        return tokenPart.contains("://");
    }

    /** 构建产物目录里的路径不算「仓库里应存在的源文件」 */
    private static boolean isBuildOutputPath(String norm) {
        String lf = norm.toLowerCase();
        return lf.contains("/target/") || lf.startsWith("target/")
                || lf.contains("/dist/") || lf.startsWith("dist/")
                || lf.contains("/node_modules/") || lf.startsWith("node_modules/")
                || lf.contains("/release/") || lf.startsWith("release/");
    }

    private static String nounKey(String noun) {
        return switch (noun) {
            case "猫", "猫咪" -> "cat";
            case "事件", "救助事件" -> "event";
            case "志愿者" -> "volunteer";
            case "账号", "用户" -> "account";
            default -> null;
        };
    }

    private static boolean tryCap(Map<String, Integer> cap, String rule, int max) {
        int n = cap.getOrDefault(rule, 0);
        if (n >= max) return false;
        cap.put(rule, n + 1);
        return true;
    }
}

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
 * 8 类句式/词表（FILE / JAR_COUNT / TABLE_COUNT / ENDPOINT_COUNT / DATA_COUNT / NPM_SCRIPT / ROLE / TECH）
 * + 2 项专项检查：TREE（清单代码块里的目录树条目）、CONFLICT（同一 claim_key 在文档内出现两个不一致的声称值）。
 * 宁可漏抽不可乱抽：抽出来的每条都要有确定性的核验探针。
 */
public final class ClaimExtractor {

    private ClaimExtractor() { }

    private static final Pattern FILE_P = Pattern.compile(
            "([A-Za-z0-9_\\-./\\\\]+\\.(?:example|template|sample|bat|cmd|sh|ps1|exe|sql|json|properties|xml|ya?ml|md|txt|mjs|cjs|js|ts|tsx|vue|java|html|css|png|jpg|jpeg|ico|jar|war))(?![A-Za-z0-9_])",
            Pattern.CASE_INSENSITIVE);

    // ---- 数量型：支持阿拉伯数字、中文数字（二~九十九，排除单独的「一」避免“一只猫”类叙述）、
    //      约数（约/近/左右/余/多）、区间（5~6）、下界（超过/至少/≥）、上界（不到/最多/≤） ----
    private static final String NUM_TOK = "(?:[0-9]+|[二两三四五六七八九]?十[一二三四五六七八九]?|[二两三四五六七八九])";
    private static final String NUM_PRE = "(大约|约|近|接近|超过|至少|不少于|大于|多于|不到|小于|至多|最多|不超过)?\\s*";
    private static final String NUM_RANGE = "(?:\\s*(?:~|～|—|-|到|至)\\s*(" + NUM_TOK + "))?";
    private static final String NUM_SUF = "\\s*(余|多|左右|以上|以下|以内)?";

    private static final Pattern JAR_P = Pattern.compile("(?i)" + NUM_PRE + "(" + NUM_TOK + ")" + NUM_RANGE
            + "\\s*(?:个|份)?\\s*jar" + NUM_SUF);
    private static final Pattern JAR_SIZE_P = Pattern.compile("(?i)(\\d+(?:\\.\\d+)?)\\s*(MB|GB)");
    private static final Pattern TABLE_P = Pattern.compile(NUM_PRE + "(" + NUM_TOK + ")" + NUM_RANGE
            + "\\s*张\\s*(?:数据)?表" + NUM_SUF);
    private static final Pattern ENDPOINT_P = Pattern.compile("(?i)" + NUM_PRE + "(" + NUM_TOK + ")" + NUM_RANGE
            + "\\s*(?:个|条)?\\s*(?:后端)?\\s*(?:API\\s*接口|API|接口)" + NUM_SUF);
    private static final Pattern DATA_P = Pattern.compile(NUM_PRE + "(" + NUM_TOK + ")" + NUM_RANGE
            + "\\s*(只|条|名|位|个)\\s*(猫咪|猫|救助事件|事件|志愿者|账号|用户)" + NUM_SUF);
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

    /**
     * 技术名词 → 在文档里的识别正则（只用于抽取，核验探针在 Probes 里）。
     * 组 1 = 声明的主版本号（可选）：写「Vue 3」「MySQL 8/9」「Servlet 6」时捕获。
     */
    private static final Map<String, Pattern> TECH = new LinkedHashMap<>();
    static {
        TECH.put("vue", Pattern.compile("(?i)\\bvue\\s*(\\d+(?:\\.\\d+){0,2})?\\b"));
        TECH.put("element-plus", Pattern.compile("(?i)element[\\s-]?plus(?:\\s*(\\d+(?:\\.\\d+){0,2}))?"));
        TECH.put("echarts", Pattern.compile("(?i)\\becharts\\s*(\\d+(?:\\.\\d+){0,2})?"));
        TECH.put("pinia", Pattern.compile("(?i)\\bpinia\\s*(\\d+(?:\\.\\d+){0,2})?"));
        TECH.put("vite", Pattern.compile("(?i)\\bvite\\s*(\\d+(?:\\.\\d+){0,2})?"));
        TECH.put("typescript", Pattern.compile("(?i)\\btypescript\\s*(\\d+(?:\\.\\d+){0,2})?"));
        TECH.put("electron", Pattern.compile("(?i)\\belectron\\s*(\\d+(?:\\.\\d+){0,2})?"));
        TECH.put("mysql", Pattern.compile("(?i)\\bmysql\\s*(\\d+(?:\\.\\d+){0,2})?"));
        TECH.put("maven", Pattern.compile("(?i)\\bmaven\\s*(\\d+(?:\\.\\d+){0,2})?"));
        TECH.put("tomcat", Pattern.compile("(?i)\\btomcat\\s*(\\d+(?:\\.\\d+){0,2})?"));
        TECH.put("gson", Pattern.compile("(?i)\\bgson\\s*(\\d+(?:\\.\\d+){0,2})?"));
        TECH.put("servlet", Pattern.compile("(?i)(?:jakarta\\s*)?servlet(?:\\s*(\\d+(?:\\.\\d+){0,2}))?"));
        TECH.put("spring-boot", Pattern.compile("(?i)spring\\s*boot(?:\\s*(\\d+(?:\\.\\d+){0,2}))?"));
        TECH.put("mybatis-plus", Pattern.compile("(?i)mybatis-?plus(?:\\s*(\\d+(?:\\.\\d+){0,2}))?"));
        TECH.put("fastapi", Pattern.compile("(?i)\\bfastapi\\s*(\\d+(?:\\.\\d+){0,2})?"));
        TECH.put("sqlite", Pattern.compile("(?i)\\bsqlite\\s*(\\d+(?:\\.\\d+){0,2})?"));
        TECH.put("redis", Pattern.compile("(?i)\\bredis\\s*(\\d+(?:\\.\\d+){0,2})?"));
        TECH.put("docker", Pattern.compile("(?i)\\bdocker\\b"));
    }

    /** 外部工具自带文件名（Tomcat 的 startup.bat 等），不在被核验仓库里 */
    private static final Set<String> EXTERNAL_FILES = Set.of(
            "startup.bat", "shutdown.bat", "catalina.bat", "catalina.sh", "setenv.bat", "setenv.sh");

    /** 「x 已被 .gitignore 忽略」这类声明 */
    private static final Pattern GITIGNORE_WORD = Pattern.compile("(?i)gitignore");

    /** 「密钥不入库」「不把真实密钥写进仓库」这类无具体文件名的声明 */
    private static final Pattern SECRET_PHRASE = Pattern.compile(
            "(?:密钥|密码|凭据|口令|令牌|token|secret|api[\\s_-]?key)[^。；;\\n]{0,24}?(?:不|别|严禁|不得|勿|禁止)[^。；;\\n]{0,10}?(?:入库|进仓库|写进|写入|提交|上传|入仓)",
            Pattern.CASE_INSENSITIVE);

    /** 反引号里的路径/文件名（用于 gitignore 声明，因为目录名没有扩展名） */
    private static final Pattern BACKTICK = Pattern.compile("`([^`\\n]{1,120})`");

    /** 文件扩展名不在 FILE_P 里、但也会出现在「被忽略」场景的（日志/环境/密钥/缓存等） */
    private static final Set<String> IGNORE_EXTS = Set.of(
            "log", "env", "local", "ini", "conf", "cfg", "toml", "lock", "sqlite", "db", "bak", "swp", "tmp",
            "pem", "key", "jks", "keystore", "p12", "pfx", "ppk", "kdbx");

    private static final int MAX_CLAIMS = 200;
    private static final int MAX_LINE_CHARS = 400;

    /** 行内豁免标记：整行不抽取。区段豁免：两者之间不抽取。 */
    private static final String IGNORE_LINE = "claimcheck:ignore-line";
    private static final String IGNORE_START = "claimcheck:ignore-start";
    private static final String IGNORE_END = "claimcheck:ignore-end";

    /** 引号里的内容是被引用/举例的说法（如「607 个 jar」），不是本仓库的声明 */
    private static final Pattern QUOTE_SPAN = Pattern.compile("「[^「」]*」|『[^『』]*』|“[^“”]*”");

    private static int capOf(String rule) {
        return switch (rule) {
            case "FILE", "TREE" -> 80;
            case "TECH" -> 20;
            case "DATA_COUNT", "ROLE" -> 12;
            case "NPM_SCRIPT" -> 10;
            case "JAR_COUNT", "TABLE_COUNT", "ENDPOINT_COUNT" -> 5;
            case "CONFLICT" -> 20;
            case "GITIGNORE" -> 10;
            default -> 20;
        };
    }

    public static List<ClaimDraft> extract(String text) {
        return extract(text, null);
    }

    /**
     * @param repoRootName 仓库根目录名（如 tnr-system）。目录树代码块首行如果是单个目录名：
     *                     与仓库根同名则视为项目根忽略（如 tnr-system/）；不同名（如 src/）则作为树的根前缀。
     */
    public static List<ClaimDraft> extract(String text, String repoRootName) {
        List<ClaimDraft> out = new ArrayList<>();
        if (text == null || text.isEmpty()) return out;

        String[] lines = text.split("\r?\n", -1);
        Map<String, ClaimDraft> first = new LinkedHashMap<>();
        Set<String> conflicted = new HashSet<>();
        Map<String, Integer> cap = new HashMap<>();
        boolean ignoring = false;
        boolean inFence = false;
        boolean treeRootDecided = false;
        String treeRoot = "";
        List<TreeEntry> treeStack = new ArrayList<>();

        for (int i = 0; i < lines.length && out.size() < MAX_CLAIMS; i++) {
            String raw = lines[i];
            if (raw == null || raw.isBlank()) continue;
            if (raw.contains(IGNORE_START)) { ignoring = true; continue; }
            if (raw.contains(IGNORE_END)) { ignoring = false; continue; }
            if (ignoring || raw.contains(IGNORE_LINE)) continue;

            String trimmedRaw = raw.trim();
            if (trimmedRaw.startsWith("```")) {
                inFence = !inFence;
                treeStack.clear();
                treeRootDecided = false;
                treeRoot = "";
                continue;
            }

            String line = raw.length() > MAX_LINE_CHARS ? raw.substring(0, MAX_LINE_CHARS) : raw;
            String text400 = line.trim();
            int lineNo = i + 1;

            // 疑问句（行尾 ? / ？）不是断言，不抽
            if (trimmedRaw.endsWith("?") || trimmedRaw.endsWith("？")) continue;

            // ---- TREE：清单代码块里的目录树条目（├── / └── 缩进还原完整相对路径）----
            if (inFence) {
                if (!treeRootDecided) {
                    treeRootDecided = true;
                    String t = trimmedRaw;
                    if (t.matches("[A-Za-z0-9_\\-./]+/?")) {
                        String base = t.endsWith("/") ? t.substring(0, t.length() - 1) : t;
                        if (!base.isEmpty() && (repoRootName == null || !base.equalsIgnoreCase(repoRootName))) {
                            treeRoot = t.endsWith("/") ? t : t + "/";
                        }
                    }
                }
                String tp = treePathOf(raw, treeStack, treeRoot);
                if (tp != null) {
                    String keyPath = tp.endsWith("/") ? tp.substring(0, tp.length() - 1) : tp;
                    record(out, first, conflicted, cap, "TREE", "TREE:" + keyPath.toLowerCase(), text400, lineNo, tp);
                }
            }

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
                record(out, first, conflicted, cap, "FILE", "FILE:" + norm.toLowerCase(), text400, lineNo, norm);
            }

            // ---- GITIGNORE：「x 已被 .gitignore 忽略」 / 「密钥不入库」 ----
            if (!inFence && isGitignoreClaimLine(scan)) {
                for (String tok : ignorePathTokens(scan)) {
                    String norm = tok.replace('\\', '/');
                    while (norm.startsWith("./")) norm = norm.substring(2);
                    while (norm.endsWith("/")) norm = norm.substring(0, norm.length() - 1);
                    if (norm.isEmpty() || norm.contains("..") || norm.startsWith("/")) continue;
                    if (norm.equalsIgnoreCase(".gitignore") || norm.equalsIgnoreCase("gitignore")) continue;
                    record(out, first, conflicted, cap, "GITIGNORE", "GITIGNORE:" + norm.toLowerCase(), text400, lineNo, norm);
                }
            }
            if (!inFence && SECRET_PHRASE.matcher(scan).find()) {
                record(out, first, conflicted, cap, "GITIGNORE", "GITIGNORE:secrets", text400, lineNo, "secrets");
            }

            // ---- JAR_COUNT（可带体积：「607 个 jar / 23MB」）----
            Matcher m = JAR_P.matcher(scan);
            if (m.find()) {
                String spec = specOf(m.group(1), m.group(2), m.group(3), m.group(4));
                if (spec != null) {
                    String tail = scan.substring(m.end());
                    if (tail.length() > 30) tail = tail.substring(0, 30);
                    Matcher ms = JAR_SIZE_P.matcher(tail);
                    if (ms.find()) spec = spec + " / " + ms.group(1) + ms.group(2).toUpperCase();
                    record(out, first, conflicted, cap, "JAR_COUNT", "JAR_COUNT", text400, lineNo, spec);
                }
            }

            // ---- TABLE_COUNT ----
            m = TABLE_P.matcher(scan);
            if (m.find()) {
                String spec = specOf(m.group(1), m.group(2), m.group(3), m.group(4));
                if (spec != null) record(out, first, conflicted, cap, "TABLE_COUNT", "TABLE_COUNT", text400, lineNo, spec);
            }

            // ---- ENDPOINT_COUNT ----
            m = ENDPOINT_P.matcher(scan);
            if (m.find()) {
                String spec = specOf(m.group(1), m.group(2), m.group(3), m.group(4));
                if (spec != null) record(out, first, conflicted, cap, "ENDPOINT_COUNT", "ENDPOINT_COUNT", text400, lineNo, spec);
            }

            // ---- DATA_COUNT ----
            m = DATA_P.matcher(scan);
            while (m.find()) {
                String noun = nounKey(m.group(5));
                if (noun == null) continue;
                // 「有 3 条事件的猫」「每只猫 …」是单条记录/实例描述，不是总量声明
                if (isInstanceCount(scan, m.start(2))) continue;
                String spec = specOf(m.group(1), m.group(2), m.group(3), m.group(6));
                if (spec == null) continue;
                record(out, first, conflicted, cap, "DATA_COUNT", "DATA_COUNT:" + noun, text400, lineNo, spec);
            }

            // ---- NPM_SCRIPT ----
            m = NPM_P.matcher(scan);
            while (m.find()) {
                String name = m.group(1);
                record(out, first, conflicted, cap, "NPM_SCRIPT", "NPM_SCRIPT:" + name, text400, lineNo, name);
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
                record(out, first, conflicted, cap, "ROLE", "ROLE:" + t, text400, lineNo, t);
            }

            // ---- TECH ----
            for (Map.Entry<String, Pattern> e : TECH.entrySet()) {
                Pattern p = e.getValue();
                Matcher tm = p.matcher(scan);
                if (!tm.find()) continue;
                String ver = tm.groupCount() >= 1 ? tm.group(1) : null;
                String exp = (ver == null || ver.isBlank()) ? e.getKey() : e.getKey() + " " + ver.trim();
                record(out, first, conflicted, cap, "TECH", "TECH:" + e.getKey(), text400, lineNo, exp);
            }
        }
        return out;
    }

    /** 记一条候选声明；同 key 第二次出现且声称值冲突时，补一条 CONFLICT 声明 */
    private static void record(List<ClaimDraft> out, Map<String, ClaimDraft> first, Set<String> conflicted,
                               Map<String, Integer> cap, String ruleId, String key, String text400,
                               int lineNo, String expected) {
        ClaimDraft prev = first.get(key);
        if (prev == null) {
            if (!tryCap(cap, ruleId, capOf(ruleId))) return;
            ClaimDraft d = new ClaimDraft(ruleId, key, text400, lineNo, expected);
            first.put(key, d);
            out.add(d);
            return;
        }
        if (!conflicts(ruleId, prev.expected, expected)) return;
        if (!conflicted.add(key)) return;
        if (out.size() >= MAX_CLAIMS) return;
        String ex = "第 " + prev.docLine + " 行写 " + prev.expected + "；本处写 " + expected;
        out.add(new ClaimDraft("CONFLICT", "CONFLICT:" + key, text400, lineNo, ex));
    }

    /** 同 key 两处声称值是否真的互相矛盾（只是写法不同不算） */
    private static boolean conflicts(String ruleId, String a, String b) {
        if (a == null || b == null) return false;
        if (a.equalsIgnoreCase(b)) return false;
        switch (ruleId) {
            case "JAR_COUNT":
            case "TABLE_COUNT":
            case "ENDPOINT_COUNT":
            case "DATA_COUNT": {
                NumSpec na = NumSpec.parse(a), nb = NumSpec.parse(b);
                if (na != null && nb != null) return na.conflictsWith(nb);
                return !a.equalsIgnoreCase(b);
            }
            default:
                return false;
        }
    }

    /** 把文档里的数量写法规范成 NumSpec 能解析的文本（"607"、"约 20"、"5~6"、"≥ 20"、"≤ 20"）；解析不了返回 null */
    private static String specOf(String pre, String a, String b, String suf) {
        Integer n1 = toInt(a);
        if (n1 == null) return null;
        if (b != null && !b.isBlank()) {
            Integer n2 = toInt(b);
            if (n2 == null) return null;
            return Math.min(n1, n2) + "~" + Math.max(n1, n2);
        }
        if (pre != null && !pre.isBlank()) {
            switch (pre) {
                case "大约": case "约": case "近": case "接近": return "约 " + n1;
                case "超过": case "至少": case "不少于": case "大于": case "多于": return "≥ " + n1;
                case "不到": case "小于": case "至多": case "最多": case "不超过": return "≤ " + n1;
                default: break;
            }
        }
        if (suf != null && !suf.isBlank()) {
            switch (suf) {
                case "余": case "多": case "左右": return "约 " + n1;
                case "以上": return "≥ " + n1;
                case "以下": case "以内": return "≤ " + n1;
                default: break;
            }
        }
        return String.valueOf(n1);
    }

    /** 数字 token → 整数：阿拉伯数字或中文数字（二~九十九） */
    private static Integer toInt(String token) {
        if (token == null) return null;
        String t = token.trim();
        if (t.isEmpty()) return null;
        boolean digits = true;
        for (int i = 0; i < t.length(); i++) {
            if (!Character.isDigit(t.charAt(i))) { digits = false; break; }
        }
        if (digits) {
            try { return Integer.parseInt(t); } catch (Exception e) { return null; }
        }
        int ten = t.indexOf('十');
        if (ten >= 0) {
            int tens = ten == 0 ? 1 : cnDigit(t.charAt(0));
            int ones = ten == t.length() - 1 ? 0 : cnDigit(t.charAt(t.length() - 1));
            if (tens < 0 || ones < 0) return null;
            return tens * 10 + ones;
        }
        if (t.length() == 1) {
            int d = cnDigit(t.charAt(0));
            return d < 0 ? null : d;
        }
        return null;
    }

    private static int cnDigit(char c) {
        return switch (c) {
            case '零' -> 0;
            case '一' -> 1;
            case '二', '两' -> 2;
            case '三' -> 3;
            case '四' -> 4;
            case '五' -> 5;
            case '六' -> 6;
            case '七' -> 7;
            case '八' -> 8;
            case '九' -> 9;
            default -> -1;
        };
    }

    /** 目录树条目：缩进位置 + 还原出的完整相对路径 */
    private static final class TreeEntry {
        final int indent;
        final String path;

        TreeEntry(int indent, String path) {
            this.indent = indent;
            this.path = path;
        }
    }

    /**
     * 解析一行目录树条目，按缩进栈找父条目（比固定 4 列/级能容忍 2 空格、3 空格等缩进），
     * 返回当前条目的完整相对路径（目录以 / 结尾）；不是树条目返回 null。
     */
    private static String treePathOf(String raw, List<TreeEntry> stack, String treeRoot) {
        int p1 = raw.indexOf("├──"), p2 = raw.indexOf("└──");
        int pos = p1 >= 0 ? p1 : p2;
        if (pos < 0) return null;
        String rest = raw.substring(pos + 3).trim();
        if (rest.isEmpty()) return null;
        int sp = 0;
        while (sp < rest.length() && !Character.isWhitespace(rest.charAt(sp))) sp++;
        String name = rest.substring(0, sp);
        if (name.isEmpty() || name.length() > 160) return null;
        if (!name.matches("[A-Za-z0-9_\\-./]+")) return null;
        while (!stack.isEmpty() && stack.get(stack.size() - 1).indent >= pos) {
            stack.remove(stack.size() - 1);
        }
        String parent = stack.isEmpty() ? (treeRoot == null ? "" : treeRoot) : stack.get(stack.size() - 1).path;
        String path = parent + name;
        if (path.startsWith("/") || path.contains("..")) return null;
        stack.add(new TreeEntry(pos, path));
        return path;
    }

    /** 「有 3 条事件的猫」「每只猫有 3 条事件」是实例描述，不是总量声明 */
    private static boolean isInstanceCount(String scan, int numberStart) {
        int k = numberStart - 1;
        while (k >= 0 && (scan.charAt(k) == ' ' || scan.charAt(k) == '\t')) k--;
        if (k < 0) return false;
        char c = scan.charAt(k);
        return c == '有' || c == '每';
    }

    /** 一行是不是「x 已被 .gitignore 忽略」这类声明：gitignore 前后 20 字内要有「已被/已加入/列入」或「忽略」 */
    private static boolean isGitignoreClaimLine(String scan) {
        Matcher m = GITIGNORE_WORD.matcher(scan);
        while (m.find()) {
            int s = m.start(), e = m.end();
            String before = scan.substring(Math.max(0, s - 20), s);
            String after = scan.substring(e, Math.min(scan.length(), e + 20));
            if (after.contains("忽略")) return true;
            if (before.contains("已被") || before.contains("已加入") || before.contains("列入")
                    || before.contains("已进") || before.contains("已放")) return true;
        }
        return false;
    }

    /** 收集一行里可能是「被忽略的文件 / 目录」的 token：反引号里的路径（目录没有扩展名）+ 文件名正则命中的 */
    private static List<String> ignorePathTokens(String scan) {
        List<String> out = new ArrayList<>();
        Matcher b = BACKTICK.matcher(scan);
        while (b.find()) {
            String t = b.group(1).trim();
            if (!out.contains(t) && looksLikeIgnoredPath(t)) out.add(t);
        }
        Matcher f = FILE_P.matcher(scan);
        while (f.find()) {
            String t = f.group(1);
            if (!out.contains(t) && looksLikeIgnoredPath(t)) out.add(t);
        }
        return out;
    }

    /** 像不像一个「会被 .gitignore 忽略」的文件/目录：目录路径、常见扩展名、dotfile 白名单；排除命令与参数 */
    private static boolean looksLikeIgnoredPath(String t) {
        if (t == null) return false;
        t = t.trim();
        if (t.isEmpty() || t.length() > 120) return false;
        if (t.startsWith("-") || t.startsWith("~") || t.startsWith("http") || t.contains("://")) return false;
        if (t.contains("=") || t.contains(" ") || t.contains("<") || t.contains(">") || t.contains("$")
                || t.contains("*") || t.contains("|")) return false;
        if (FILE_P.matcher(t).matches()) return true;
        if (t.endsWith("/")) return t.length() > 1;                    // 目录路径
        if (isDotFileNoise(t)) return false;
        if (t.startsWith(".") && !t.contains("/")) return true;         // .env / .npmrc 这类点文件
        String last = t.contains("/") ? t.substring(t.lastIndexOf('/') + 1) : t;
        int dot = last.lastIndexOf('.');
        if (dot <= 0 || dot == last.length() - 1) return false;
        return IGNORE_EXTS.contains(last.substring(dot + 1).toLowerCase());
    }

    /** .gitignore 这种点名的是真文件，而 `.example` `.json` 这类只是泛指 */
    private static boolean isDotFileNoise(String t) {
        if (!t.startsWith(".") || t.contains("/")) return false;
        String lo = t.toLowerCase();
        return !(lo.equals(".env") || lo.startsWith(".env.") || lo.equals(".npmrc")
                || lo.equals(".pypirc") || lo.equals(".netrc") || lo.equals(".dockerignore"));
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

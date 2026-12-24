package com.claimcheck.analyze;

import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.regex.PatternSyntaxException;

/**
 * 读 gitleaks 的默认规则文件（config/gitleaks.toml，MIT），只解析它用到的 TOML 子集：
 * [[rules]]、[[rules.allowlists]]、[allowlist] 三段，以及字符串 / 三引号字符串 / 数组 / 数字四种值。
 * Go(RE2) 与 Java 正则的差别做最小转写：(?P&lt;name&gt;) → (?&lt;name&gt;)、[[:alnum:]] → [A-Za-z0-9]。
 */
public final class GitleaksConfig {

    public static final class Allowlist {
        public boolean isAnd = false;          // condition = "and"
        public String regexTarget = "secret";  // secret | match | line
        public final List<Pattern> regexes = new ArrayList<>();
        public final List<Pattern> paths = new ArrayList<>();
        public final List<String> stopwords = new ArrayList<>();
    }

    public static final class Rule {
        public String id = "";
        public String description = "";
        public Pattern regex;
        public Pattern path;                   // 只对匹配该路径的文件生效（path 字段）
        public double entropy;                 // 0 表示不检查
        public int secretGroup;                // 0 表示取第一个非空捕获组
        public final List<String> keywords = new ArrayList<>();
        public final List<Allowlist> allowlists = new ArrayList<>();
    }

    public static final class Config {
        public final List<Rule> rules = new ArrayList<>();
        public final List<Allowlist> globalAllowlists = new ArrayList<>();
        public final List<String> compileErrors = new ArrayList<>();
    }

    private GitleaksConfig() { }

    /** 从 classpath 读内置的 gitleaks 默认规则 */
    public static Config loadDefault() {
        try (InputStream in = GitleaksConfig.class.getResourceAsStream("/secret/gitleaks.toml")) {
            if (in == null) {
                Config c = new Config();
                c.compileErrors.add("classpath 里没有 /secret/gitleaks.toml");
                return c;
            }
            return parse(new String(in.readAllBytes(), StandardCharsets.UTF_8));
        } catch (Exception e) {
            Config c = new Config();
            c.compileErrors.add("读取 gitleaks.toml 失败：" + e.getMessage());
            return c;
        }
    }

    public static Config parse(String text) {
        Config cfg = new Config();
        String[] lines = text.split("\r?\n", -1);
        Rule curRule = null;
        Allowlist curAllow = null;

        for (int i = 0; i < lines.length; i++) {
            String t = lines[i].trim();
            if (t.isEmpty() || t.startsWith("#")) continue;

            if (t.startsWith("[[") && t.endsWith("]]")) {
                String name = t.substring(2, t.length() - 2).trim();
                if ("rules".equals(name)) {
                    curRule = new Rule();
                    cfg.rules.add(curRule);
                    curAllow = null;
                } else if ("rules.allowlists".equals(name)) {
                    if (curRule != null) {
                        curAllow = new Allowlist();
                        curRule.allowlists.add(curAllow);
                    }
                } else {
                    curAllow = null;   // 其他段（rules.required 等）忽略
                }
                continue;
            }
            if (t.startsWith("[") && t.endsWith("]")) {
                String name = t.substring(1, t.length() - 1).trim();
                curRule = null;
                curAllow = null;
                if ("allowlist".equals(name)) {
                    curAllow = new Allowlist();
                    cfg.globalAllowlists.add(curAllow);
                }
                continue;
            }

            int eq = t.indexOf('=');
            if (eq < 0) continue;
            String key = t.substring(0, eq).trim();
            StringBuilder sb = new StringBuilder(t.substring(eq + 1).trim());
            while (!valueComplete(sb.toString()) && i + 1 < lines.length) {
                i++;
                sb.append('\n').append(lines[i]);
            }
            String val = sb.toString().trim();

            try {
                if (curAllow != null) {
                    assignAllowlist(curAllow, key, val, cfg);
                } else if (curRule != null) {
                    assignRule(curRule, key, val, cfg);
                }
            } catch (Exception e) {
                cfg.compileErrors.add("解析 " + key + " 失败：" + e.getMessage());
            }
        }
        return cfg;
    }

    private static void assignRule(Rule r, String key, String val, Config cfg) {
        switch (key) {
            case "id" -> r.id = stringValue(val);
            case "description" -> r.description = stringValue(val);
            case "regex" -> r.regex = compile(translate(stringValue(val)), r.id, cfg);
            case "path" -> r.path = compile(translate(stringValue(val)), r.id + ".path", cfg);
            case "entropy" -> r.entropy = Double.parseDouble(val.trim());
            case "secretGroup" -> r.secretGroup = Integer.parseInt(val.trim());
            case "keywords" -> r.keywords.addAll(arrayValues(val));
            default -> { /* tags 等字段不关心 */ }
        }
    }

    private static void assignAllowlist(Allowlist a, String key, String val, Config cfg) {
        switch (key) {
            case "condition" -> a.isAnd = "and".equalsIgnoreCase(stringValue(val));
            case "regexTarget" -> a.regexTarget = stringValue(val);
            case "regexes" -> {
                for (String s : arrayValues(val)) {
                    Pattern p = compile(translate(s), "allowlist.regex", cfg);
                    if (p != null) a.regexes.add(p);
                }
            }
            case "paths" -> {
                for (String s : arrayValues(val)) {
                    Pattern p = compile(translate(s), "allowlist.path", cfg);
                    if (p != null) a.paths.add(p);
                }
            }
            case "stopwords" -> a.stopwords.addAll(arrayValues(val));
            default -> { }
        }
    }

    private static Pattern compile(String src, String what, Config cfg) {
        try {
            return Pattern.compile(src);
        } catch (PatternSyntaxException e) {
            String snip = src.length() > 160 ? src.substring(0, 160) + "…" : src;
            cfg.compileErrors.add(what + " 正则编译失败：" + e.getDescription() + " | " + snip);
            return null;
        }
    }

    /** RE2 → Java 正则的少量转写：命名组语法/名字字符、POSIX 字符类、不必要的花括号 */
    static String translate(String re) {
        String s = re.replace("(?P<", "(?<");
        // Java 的命名组名字只允许字母数字：把 key_ops 这种下划线去掉
        Matcher m = Pattern.compile("\\(\\?<([A-Za-z][A-Za-z0-9_]*)>").matcher(s);
        StringBuffer sb = new StringBuffer();
        while (m.find()) {
            m.appendReplacement(sb, Matcher.quoteReplacement("(?<" + m.group(1).replace("_", "") + ">"));
        }
        m.appendTail(sb);
        s = sb.toString()
                .replace("[[:alnum:]]", "[A-Za-z0-9]")
                .replace("[[:alpha:]]", "[A-Za-z]")
                .replace("[[:digit:]]", "[0-9]");
        return escapeBareBraces(s);
    }

    /** RE2 允许字面量的 `{`（如 {\d+}）。Java 会把不在合法量词位置的 `{` 当语法错，这里把它转义 */
    private static String escapeBareBraces(String s) {
        StringBuilder out = new StringBuilder(s.length() + 8);
        boolean inClass = false;
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c == '\\' && i + 1 < s.length()) {
                out.append(c).append(s.charAt(i + 1));
                i++;
                continue;
            }
            if (c == '[') inClass = true;
            else if (c == ']') inClass = false;
            if (c == '{' && !inClass && !isQuantifier(s, i)) {
                out.append("\\{");
            } else {
                out.append(c);
            }
        }
        return out.toString();
    }

    private static boolean isQuantifier(String s, int i) {
        int j = i + 1;
        int start = j;
        while (j < s.length() && Character.isDigit(s.charAt(j))) j++;
        if (j == start) return false;
        if (j < s.length() && s.charAt(j) == ',') {
            j++;
            while (j < s.length() && Character.isDigit(s.charAt(j))) j++;
        }
        return j < s.length() && s.charAt(j) == '}';
    }

    // ------------------------------------------------------------ 值解析

    private static boolean valueComplete(String s) {
        String t = s.trim();
        if (t.isEmpty()) return false;
        if (t.startsWith("'''")) return t.indexOf("'''", 3) >= 0;
        if (t.startsWith("\"\"\"")) return t.indexOf("\"\"\"", 3) >= 0;
        if (t.startsWith("'")) return t.indexOf('\'', 1) >= 0;
        if (t.startsWith("\"")) return closingQuote(t, 1) >= 0;
        if (t.startsWith("[")) return arrayEnd(t) >= 0;
        return true;
    }

    private static int closingQuote(String s, int from) {
        for (int i = from; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c == '\\') { i++; continue; }
            if (c == '"') return i;
        }
        return -1;
    }

    private static int arrayEnd(String s) {
        int depth = 0;
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c == '\'') {
                if (s.startsWith("'''", i)) {
                    int e = s.indexOf("'''", i + 3);
                    if (e < 0) return -1;
                    i = e + 2;
                } else {
                    int e = s.indexOf('\'', i + 1);
                    if (e < 0) return -1;
                    i = e;
                }
                continue;
            }
            if (c == '"') {
                int e = closingQuote(s, i + 1);
                if (e < 0) return -1;
                i = e;
                continue;
            }
            if (c == '#') {                 // 行内注释
                int nl = s.indexOf('\n', i);
                if (nl < 0) return -1;
                i = nl;
                continue;
            }
            if (c == '[') depth++;
            else if (c == ']') {
                depth--;
                if (depth == 0) return i;
            }
        }
        return -1;
    }

    static String stringValue(String val) {
        String t = val.trim();
        if (t.startsWith("'''")) {
            int e = t.indexOf("'''", 3);
            return e < 0 ? t.substring(3) : t.substring(3, e);
        }
        if (t.startsWith("\"\"\"")) {
            int e = t.indexOf("\"\"\"", 3);
            return e < 0 ? t.substring(3) : t.substring(3, e);
        }
        if (t.startsWith("'")) {
            int e = t.indexOf('\'', 1);
            return e < 0 ? t.substring(1) : t.substring(1, e);
        }
        if (t.startsWith("\"")) {
            int e = closingQuote(t, 1);
            String body = e < 0 ? t.substring(1) : t.substring(1, e);
            return body.replace("\\\"", "\"").replace("\\n", "\n").replace("\\t", "\t").replace("\\\\", "\\");
        }
        return t;
    }

    /** 从 TOML 数组文本里取出每个字符串元素 */
    static List<String> arrayValues(String val) {
        List<String> out = new ArrayList<>();
        String t = val.trim();
        int start = t.indexOf('[');
        if (start < 0) return out;
        int end = arrayEnd(t);
        if (end < 0) end = t.length();
        int i = start + 1;
        while (i < end) {
            char c = t.charAt(i);
            if (c == '\'') {
                if (t.startsWith("'''", i)) {
                    int e = t.indexOf("'''", i + 3);
                    if (e < 0 || e > end) break;
                    out.add(t.substring(i + 3, e));
                    i = e + 3;
                } else {
                    int e = t.indexOf('\'', i + 1);
                    if (e < 0 || e > end) break;
                    out.add(t.substring(i + 1, e));
                    i = e + 1;
                }
                continue;
            }
            if (c == '"') {
                int e = closingQuote(t, i + 1);
                if (e < 0 || e > end) break;
                out.add(stringValue(t.substring(i, e + 1)));
                i = e + 1;
                continue;
            }
            i++;
        }
        return out;
    }
}

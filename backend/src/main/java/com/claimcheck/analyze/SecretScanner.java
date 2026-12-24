package com.claimcheck.analyze;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 内置的「疑似密钥 / 凭据」内容扫描（gitleaks 的窄子集）：
 * 只看常见前缀与赋值模式，不做熵计算、不看 git 历史；命中片段打码后才写进证据。
 */
public final class SecretScanner {

    private SecretScanner() { }

    /** 一条命中（片段已打码） */
    public static final class Hit {
        public final String file;
        public final int line;
        public final String kind;
        public final String excerpt;

        Hit(String file, int line, String kind, String excerpt) {
            this.file = file;
            this.line = line;
            this.kind = kind;
            this.excerpt = excerpt;
        }
    }

    /** 只扫这些扩展名的文本文件 */
    private static final Set<String> TEXT_EXT = Set.of(
            "java", "kt", "ts", "tsx", "js", "jsx", "mjs", "cjs", "vue", "json", "yml", "yaml",
            "properties", "env", "xml", "md", "txt", "sh", "bat", "cmd", "ps1", "py", "sql",
            "html", "css", "cfg", "ini", "conf", "toml", "gradle", "pem", "key", "local");

    /** 不扫的文件（没扩展名的点文件单独放行） */
    private static final Set<String> SKIP_NAMES = Set.of(
            "package-lock.json", "yarn.lock", "pnpm-lock.yaml", ".gitignore", ".gitattributes");

    private static final int MAX_HITS = 20;

    /** 规则表：标签 → 正则（组 1 是待判定的密钥本体） */
    private static final Map<String, Pattern> RULES = new LinkedHashMap<>();
    static {
        RULES.put("API Key（sk- / sk-ant-）", Pattern.compile("\\b(sk-(?:ant-|proj-)?[A-Za-z0-9_\\-]{20,})"));
        RULES.put("AWS Access Key", Pattern.compile("\\b((?:AKIA|ASIA|AGPA|AIDA|AROA)[A-Z0-9]{16})\\b"));
        RULES.put("GitHub Token", Pattern.compile("\\b((?:gh[pousr]_[A-Za-z0-9]{20,}|github_pat_[A-Za-z0-9_]{20,}))"));
        RULES.put("Slack Token", Pattern.compile("\\b(xox[baprs]-[A-Za-z0-9\\-]{10,})"));
        RULES.put("Google API Key", Pattern.compile("\\b(AIza[0-9A-Za-z_\\-]{30,})\\b"));
        RULES.put("Stripe Key", Pattern.compile("\\b((?:sk|rk)_live_[0-9a-zA-Z]{16,})\\b"));
        RULES.put("私钥块", Pattern.compile("(-----BEGIN (?:RSA |EC |DSA |OPENSSH |PGP )?PRIVATE KEY-----)"));
        RULES.put("凭据赋值（password= / api_key= 等）", Pattern.compile(
                "(?i)\\b(?:api[_-]?key|apikey|secret[_-]?key|client[_-]?secret|access[_-]?token|auth[_-]?token|token|password|passwd|pwd)\\b\\s*[:=]\\s*['\"]?([A-Za-z0-9_\\-./+=]{12,})['\"]?"));
    }

    public static List<Hit> scan(RepoContext ctx) {
        List<Hit> hits = new ArrayList<>();
        for (String f : ctx.files()) {
            if (hits.size() >= MAX_HITS) break;
            if (!shouldScan(f)) continue;
            String text = ctx.read(f, 400_000);
            if (text == null || text.isEmpty()) continue;
            List<int[]> taken = new ArrayList<>();
            // 1) 专用前缀规则先扫
            for (Map.Entry<String, Pattern> rule : RULES.entrySet()) {
                if (rule.getKey().startsWith("凭据赋值")) continue;
                Matcher m = rule.getValue().matcher(text);
                while (m.find()) {
                    String token = m.group(1);
                    if (token == null || isPlaceholder(token)) continue;
                    taken.add(new int[]{m.start(1), m.end(1)});
                    hits.add(new Hit(f, 1 + countLines(text, m.start(1)), rule.getKey(), mask(token)));
                    if (hits.size() >= MAX_HITS) break;
                }
                if (hits.size() >= MAX_HITS) break;
            }
            if (hits.size() >= MAX_HITS) break;
            // 2) 通用赋值模式：已命中过的位置不重复报（apiKey = "sk-..." 只算一条）
            for (Map.Entry<String, Pattern> rule : RULES.entrySet()) {
                if (!rule.getKey().startsWith("凭据赋值")) continue;
                Matcher m = rule.getValue().matcher(text);
                while (m.find()) {
                    String token = m.group(1);
                    if (token == null || isPlaceholder(token) || overlaps(taken, m.start(1), m.end(1))) continue;
                    hits.add(new Hit(f, 1 + countLines(text, m.start(1)), rule.getKey(), mask(token)));
                    if (hits.size() >= MAX_HITS) break;
                }
            }
        }
        return hits;
    }

    private static boolean overlaps(List<int[]> ranges, int start, int end) {
        for (int[] r : ranges) {
            if (start < r[1] && r[0] < end) return true;
        }
        return false;
    }

    static boolean shouldScan(String rel) {
        String lf = rel.toLowerCase(Locale.ROOT).replace('\\', '/');
        if (lf.startsWith("release/") || lf.contains("/release/")) return false;
        if (lf.contains("/dist/") || lf.contains("/node_modules/") || lf.contains("/target/")) return false;
        if (lf.endsWith(".min.js") || lf.endsWith(".map")) return false;
        if (lf.endsWith(".example") || lf.endsWith(".sample") || lf.endsWith(".template")) return false;
        String base = lf.contains("/") ? lf.substring(lf.lastIndexOf('/') + 1) : lf;
        if (SKIP_NAMES.contains(base)) return false;
        if (base.startsWith(".env")) return true;                       // .env / .env.local 要扫
        int dot = base.lastIndexOf('.');
        if (dot < 0) return false;
        String ext = base.substring(dot + 1);
        return TEXT_EXT.contains(ext);
    }

    /** 占位符 / 显然不是真密钥的值不算命中 */
    static boolean isPlaceholder(String token) {
        String lo = token.toLowerCase(Locale.ROOT);
        for (String p : new String[]{"example", "your", "placeholder", "changeme", "todo", "sample",
                "dummy", "fake", "xxx", "***", "<", ">", "your_", "replace", "redacted"}) {
            if (lo.contains(p)) return true;
        }
        // 只有一两种字符（aaaaaaa… / 123123…）的也放过
        int distinct = (int) token.chars().distinct().count();
        if (distinct < 5) return true;
        // 凭据赋值模式：值里既要有字母又要有数字，避免 application/json 这种
        return !(token.chars().anyMatch(Character::isDigit) && token.chars().anyMatch(Character::isLetter));
    }

    /** 打码：只留前 4 后 4，中间用省略号 */
    static String mask(String token) {
        if (token.startsWith("-----BEGIN")) return token;
        if (token.length() <= 8) return token.substring(0, Math.min(2, token.length())) + "…";
        return token.substring(0, 4) + "…" + token.substring(token.length() - 4);
    }

    private static int countLines(String s, int endIndex) {
        int n = 0;
        int end = Math.min(endIndex, s.length());
        for (int i = 0; i < end; i++) if (s.charAt(i) == '\n') n++;
        return n;
    }
}

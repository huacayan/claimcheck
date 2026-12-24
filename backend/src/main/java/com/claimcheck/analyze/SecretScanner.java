package com.claimcheck.analyze;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 内置的「疑似密钥 / 凭据」内容扫描。
 * 规则直接读 gitleaks 的默认规则表（config/gitleaks.toml，MIT，222 条），
 * 判定顺序也照 gitleaks：正则命中 → 取密钥（secretGroup 或第一个非空捕获组）→ 熵阈值 →
 * gitleaks:allow 行内豁免 → 全局 / 规则级 allowlist（正则、路径、stopword）。
 * 只扫当前工作区文本文件，不查 git 历史；命中片段打码后才写进证据。
 */
public final class SecretScanner {

    private SecretScanner() { }

    /** 一条命中（片段已打码） */
    public static final class Hit {
        public final String file;
        public final int line;
        public final String kind;       // gitleaks 规则 id，如 aws-access-token
        public final String excerpt;    // 打码后的密钥片段

        Hit(String file, int line, String kind, String excerpt) {
            this.file = file;
            this.line = line;
            this.kind = kind;
            this.excerpt = excerpt;
        }
    }

    private static final int MAX_HITS = 20;
    private static final int MAX_CHARS_PER_FILE = 400_000;

    /** 不扫的二进制 / 压缩 / 字体 / 媒体扩展名 */
    private static final Set<String> BINARY_EXT = Set.of(
            "png", "jpg", "jpeg", "gif", "ico", "bmp", "webp", "pdf", "zip", "jar", "war", "class",
            "exe", "dll", "so", "dylib", "bin", "woff", "woff2", "ttf", "eot", "otf", "mp3", "mp4",
            "mov", "gz", "7z", "rar", "tar", "xlsx", "docx", "pptx", "sqlite", "db", "pyc", "o", "a",
            "psd", "tif", "tiff", "avif", "wav", "flac", "ogg", "webm", "svgz");

    private static final Set<String> SKIP_NAMES = Set.of(
            "package-lock.json", "yarn.lock", "pnpm-lock.yaml", "npm-shrinkwrap.json");

    /** 运行时：gitleaks 规则（专用规则在前，general api / sk- 这类宽泛规则垫底，避免抢位置） */
    private static final class Runtime {
        final List<GitleaksConfig.Rule> rules;
        final List<GitleaksConfig.Allowlist> global;
        final List<String> errors;

        Runtime(List<GitleaksConfig.Rule> rules, List<GitleaksConfig.Allowlist> global, List<String> errors) {
            this.rules = rules;
            this.global = global;
            this.errors = errors;
        }
    }

    private static final Runtime RT = load();

    private static Runtime load() {
        GitleaksConfig.Config cfg = GitleaksConfig.loadDefault();
        List<GitleaksConfig.Rule> rules = new ArrayList<>(cfg.rules);
        rules.addAll(customRules());
        // 宽泛规则（generic-api-key / generic-sk-key）排最后：同位置先由专用规则报
        List<String> generic = List.of("generic-api-key", "generic-sk-key");
        rules.sort(Comparator.comparingInt(r -> generic.contains(r.id) ? 1 : 0));
        return new Runtime(rules, cfg.globalAllowlists, cfg.compileErrors);
    }

    /** 公开给测试/诊断：加载到的规则数、编译失败信息 */
    static int ruleCount() {
        return RT.rules.size();
    }

    static List<String> loadErrors() {
        return RT.errors;
    }

    /**
     * gitleaks 默认规则里没有 DeepSeek 这类「sk- + 长串」的通用规则（openai-api-key 要求中间有 T3BlbkFJ），
     * 所以补一条通用的 sk- 规则（关键词 sk-，熵阈值 3.0，示例/占位词进 allowlist）。
     */
    private static List<GitleaksConfig.Rule> customRules() {
        GitleaksConfig.Rule sk = new GitleaksConfig.Rule();
        sk.id = "generic-sk-key";
        sk.description = "sk- 开头的通用 API Key（DeepSeek 等 OpenAI 兼容服务；gitleaks 默认规则只认带 T3BlbkFJ 的 OpenAI key）";
        sk.regex = Pattern.compile("(?<![A-Za-z0-9_-])(sk-[A-Za-z0-9_-]{20,})(?![A-Za-z0-9_-])");
        sk.entropy = 3.0;
        sk.keywords.add("sk-");
        GitleaksConfig.Allowlist al = new GitleaksConfig.Allowlist();
        al.regexes.add(Pattern.compile("(?i)(example|your|placeholder|changeme|dummy|sample|fake|xxx|test)"));
        sk.allowlists.add(al);
        return List.of(sk);
    }

    public static List<Hit> scan(RepoContext ctx) {
        List<Hit> hits = new ArrayList<>();
        for (String f : ctx.files()) {
            if (hits.size() >= MAX_HITS) break;
            if (!shouldScan(f)) continue;
            String text = ctx.read(f, MAX_CHARS_PER_FILE);
            if (text == null || text.isEmpty() || text.indexOf('\0') >= 0) continue;
            String lower = text.toLowerCase(Locale.ROOT);
            String normPath = f.replace('\\', '/');
            if (allowedByGlobalPath(normPath)) continue;

            List<int[]> taken = new ArrayList<>();
            for (GitleaksConfig.Rule rule : RT.rules) {
                if (hits.size() >= MAX_HITS) break;
                if (rule.path != null && !rule.path.matcher(normPath).find()) continue;
                if (rule.regex == null) {
                    // 只有 path 的规则（如 pkcs12-file）：文件存在即命中
                    if (rule.path != null && !overlaps(taken, 0, 1)) {
                        taken.add(new int[]{0, 1});
                        hits.add(new Hit(f, 1, rule.id, nameOf(normPath)));
                    }
                    continue;
                }
                if (!keywordHit(rule, lower)) continue;

                Matcher m = rule.regex.matcher(text);
                int guard = 0;
                while (m.find() && guard++ < 200) {
                    if (hits.size() >= MAX_HITS) break;
                    String match = m.group();
                    String secret = extractSecret(rule, m);
                    if (secret == null || secret.isEmpty()) continue;
                    if (overlaps(taken, m.start(), m.end())) continue;

                    int lineStart = text.lastIndexOf('\n', m.start()) + 1;
                    int lineEnd = text.indexOf('\n', m.end());
                    if (lineEnd < 0) lineEnd = text.length();
                    String lineText = text.substring(lineStart, Math.min(lineEnd, lineStart + 400));
                    if (lineText.contains("gitleaks:allow")) continue;      // 与 gitleaks 一致的行内豁免

                    if (rule.entropy != 0.0 && shannonEntropy(secret) <= rule.entropy) continue;
                    if (allowedBy(RT.global, f, secret, match, lineText)) continue;
                    if (allowedBy(rule.allowlists, f, secret, match, lineText)) continue;

                    taken.add(new int[]{m.start(), m.end()});
                    int line = 1 + countLines(text, m.start());
                    hits.add(new Hit(f, line, rule.id, mask(secret)));
                }
            }
        }
        return hits;
    }

    private static boolean keywordHit(GitleaksConfig.Rule rule, String lowerText) {
        if (rule.keywords.isEmpty()) return true;
        for (String k : rule.keywords) {
            if (lowerText.contains(k.toLowerCase(Locale.ROOT))) return true;
        }
        return false;
    }

    /** gitleaks 的取密钥规则：secretGroup > 0 用它；否则取第一个非空捕获组；没有捕获组用整段匹配 */
    private static String extractSecret(GitleaksConfig.Rule rule, Matcher m) {
        String secret = m.group();
        int gc = m.groupCount();
        if (gc >= 1) {
            if (rule.secretGroup > 0) {
                if (gc >= rule.secretGroup) secret = m.group(rule.secretGroup);
            } else {
                for (int g = 1; g <= gc; g++) {
                    String v = m.group(g);
                    if (v != null && !v.isEmpty()) { secret = v; break; }
                }
            }
        }
        return secret;
    }

    private static boolean allowedByGlobalPath(String path) {
        for (GitleaksConfig.Allowlist a : RT.global) {
            for (Pattern p : a.paths) {
                if (p.matcher(path).find()) return true;
            }
        }
        return false;
    }

    private static boolean allowedBy(List<GitleaksConfig.Allowlist> allowlists, String path,
                                     String secret, String match, String lineText) {
        for (GitleaksConfig.Allowlist a : allowlists) {
            String target = switch (a.regexTarget) {
                case "match" -> match;
                case "line" -> lineText;
                default -> secret;
            };
            boolean regexHit = false;
            for (Pattern p : a.regexes) {
                if (p.matcher(target).find()) { regexHit = true; break; }
            }
            boolean stopwordHit = false;
            String lo = secret.toLowerCase(Locale.ROOT);
            for (String sw : a.stopwords) {
                if (lo.contains(sw.toLowerCase(Locale.ROOT))) { stopwordHit = true; break; }
            }
            boolean pathHit = false;
            for (Pattern p : a.paths) {
                if (p.matcher(path).find()) { pathHit = true; break; }
            }
            boolean allowed;
            if (a.isAnd) {
                allowed = (a.regexes.isEmpty() || regexHit)
                        && (a.stopwords.isEmpty() || stopwordHit)
                        && (a.paths.isEmpty() || pathHit);
                if (a.regexes.isEmpty() && a.stopwords.isEmpty() && a.paths.isEmpty()) allowed = false;
            } else {
                allowed = regexHit || stopwordHit;
            }
            if (allowed) return true;
        }
        return false;
    }

    /** Shannon 熵（与 gitleaks shannonEntropy 同定义） */
    static double shannonEntropy(String s) {
        if (s == null || s.isEmpty()) return 0.0;
        Map<Character, Integer> freq = new LinkedHashMap<>();
        for (int i = 0; i < s.length(); i++) freq.merge(s.charAt(i), 1, Integer::sum);
        double e = 0.0;
        for (int c : freq.values()) {
            double p = (double) c / s.length();
            e -= p * (Math.log(p) / Math.log(2));
        }
        return e;
    }

    static boolean shouldScan(String rel) {
        String lf = rel.toLowerCase(Locale.ROOT).replace('\\', '/');
        if (lf.startsWith("release/") || lf.contains("/release/")) return false;
        if (lf.contains("/dist/") || lf.contains("/node_modules/") || lf.contains("/target/")) return false;
        if (lf.endsWith(".min.js") || lf.endsWith(".map")) return false;
        if (lf.endsWith(".example") || lf.endsWith(".sample") || lf.endsWith(".template")) return false;
        String base = lf.contains("/") ? lf.substring(lf.lastIndexOf('/') + 1) : lf;
        if (SKIP_NAMES.contains(base)) return false;
        int dot = base.lastIndexOf('.');
        if (dot >= 0) {
            String ext = base.substring(dot + 1);
            if (BINARY_EXT.contains(ext)) return false;
        }
        return true;
    }

    /** 打码：只留前 4 后 4，中间用省略号 */
    static String mask(String token) {
        if (token.startsWith("-----BEGIN")) return token;
        if (token.length() <= 8) return token.substring(0, Math.min(2, token.length())) + "…";
        return token.substring(0, 4) + "…" + token.substring(token.length() - 4);
    }

    private static String nameOf(String path) {
        int ix = path.lastIndexOf('/');
        return ix >= 0 ? path.substring(ix + 1) : path;
    }

    private static boolean overlaps(List<int[]> ranges, int start, int end) {
        for (int[] r : ranges) {
            if (start < r[1] && r[0] < end) return true;
        }
        return false;
    }

    private static int countLines(String s, int endIndex) {
        int n = 0;
        int end = Math.min(endIndex, s.length());
        for (int i = 0; i < end; i++) if (s.charAt(i) == '\n') n++;
        return n;
    }
}

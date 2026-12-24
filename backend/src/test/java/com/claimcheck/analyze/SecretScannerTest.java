package com.claimcheck.analyze;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 内置密钥扫描（gitleaks 默认规则 + 引擎）：正例命中且打码、熵与 allowlist 过滤、构建产物与样例文件不扫。
 * 测试里的假密钥都由伪随机函数拼出来，避免测试源码自己命中。
 */
class SecretScannerTest {

    private static void write(Path root, String rel, String content) throws Exception {
        Path p = root.resolve(rel);
        Files.createDirectories(p.getParent());
        Files.writeString(p, content, StandardCharsets.UTF_8);
    }

    /** 伪随机串：步长与字母表长度互质，保证抽样足够散（熵够高，又不会在源码里出现字面量） */
    private static String pseudo(int n) {
        String alphabet = "aB3cD9eF2gH7iJkLmNpQrStUvWxYz015678";
        StringBuilder sb = new StringBuilder(n);
        for (int i = 0; i < n; i++) sb.append(alphabet.charAt((i * 17 + 5) % alphabet.length()));
        return sb.toString();
    }

    @Test
    void gitleaksRulesLoaded() {
        assertTrue(SecretScanner.ruleCount() >= 200, "应加载到 gitleaks 的默认规则表");
        assertTrue(SecretScanner.loadErrors().isEmpty(), "规则编译不应报错：" + SecretScanner.loadErrors());
    }

    @Test
    void findsSkKeyAndMasksIt(@TempDir Path root) throws Exception {
        String key = "sk-" + pseudo(32);
        write(root, "src/config.ts", "const x = \"" + key + "\";\n");
        List<SecretScanner.Hit> hits = SecretScanner.scan(new RepoContext(root));
        assertEquals(1, hits.size());
        SecretScanner.Hit h = hits.get(0);
        assertEquals("src/config.ts", h.file);
        assertEquals(1, h.line);
        assertEquals("generic-sk-key", h.kind);
        assertTrue(h.excerpt.contains("…"));
        assertFalse(h.excerpt.contains(key), "证据里的密钥必须打码");
    }

    @Test
    void findsAwsKeyInPropertiesFile(@TempDir Path root) throws Exception {
        String aws = "AKIA" + "Q7X3Z2M4P6R2T3V5";
        write(root, "src/main/resources/application.properties", "aws_access_key_id = " + aws + "\n");
        List<SecretScanner.Hit> hits = SecretScanner.scan(new RepoContext(root));
        assertTrue(hits.stream().anyMatch(x -> x.kind.equals("aws-access-token")), "应命中 aws-access-token：" + hits.size());
    }

    @Test
    void findsGithubToken(@TempDir Path root) throws Exception {
        String gh = "ghp_" + pseudo(36);
        write(root, "deploy/note.txt", "token: " + gh + "\n");
        List<SecretScanner.Hit> hits = SecretScanner.scan(new RepoContext(root));
        assertTrue(hits.stream().anyMatch(x -> x.kind.equals("github-pat")));
    }

    @Test
    void findsCredentialAssignment(@TempDir Path root) throws Exception {
        write(root, "deploy/settings.ini", "password = " + pseudo(22) + "\n");
        List<SecretScanner.Hit> hits = SecretScanner.scan(new RepoContext(root));
        assertEquals(1, hits.size());
        assertEquals("generic-api-key", hits.get(0).kind);
    }

    @Test
    void gitleaksAllowCommentSuppressesHit(@TempDir Path root) throws Exception {
        write(root, "deploy/settings.ini", "password = " + pseudo(22) + "  # gitleaks:allow\n");
        assertTrue(SecretScanner.scan(new RepoContext(root)).isEmpty());
    }

    @Test
    void shortAndPlaceholderValuesAreNotHits(@TempDir Path root) throws Exception {
        write(root, "src/A.java", "String pwd = \"mysql\";\n"
                + "String t = \"application/json\";\n"
                + "String example = \"sk-exampleexampleexampleexamplesk\";\n"
                + "String ph = \"password=your_password_here\";\n");
        assertTrue(SecretScanner.scan(new RepoContext(root)).isEmpty());
    }

    @Test
    void skipsReleaseDistExamplesAndLockFiles(@TempDir Path root) throws Exception {
        String key = "sk-" + pseudo(32);
        write(root, "release/dist/assets/app.js", "var k=\"" + key + "\";\n");
        write(root, "config/.env.example", "API_KEY=" + key + "\n");
        write(root, "package-lock.json", "{\"token\":\"" + key + "\"}\n");
        write(root, "src/app.min.js", "var k=\"" + key + "\";\n");
        assertTrue(SecretScanner.scan(new RepoContext(root)).isEmpty());
    }

    @Test
    void entropyRejectsLowEntropyStrings() {
        assertTrue(SecretScanner.shannonEntropy("aaaaaaaaaaaaaaaa") < 1.0);
        assertTrue(SecretScanner.shannonEntropy("aB3cD9eF2gH7iJkLmNpQrS") > 3.5);
    }
}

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

/** 内置密钥内容扫描：正例命中 + 打码、占位符与短值放过、构建产物/样例文件不扫 */
class SecretScannerTest {

    private static void write(Path root, String rel, String content) throws Exception {
        Path p = root.resolve(rel);
        Files.createDirectories(p.getParent());
        Files.writeString(p, content, StandardCharsets.UTF_8);
    }

    /** 测试用假密钥由片段拼出来，避免测试源码自己命中扫描规则 */
    private static String fakeSk() {
        return "sk-" + "9f3a".repeat(6);
    }

    @Test
    void findsSkKeyAndMasksIt(@TempDir Path root) throws Exception {
        write(root, "src/config.ts", "const apiKey = \"" + fakeSk() + "\";\n");
        List<SecretScanner.Hit> hits = SecretScanner.scan(new RepoContext(root));
        assertEquals(1, hits.size());
        SecretScanner.Hit h = hits.get(0);
        assertEquals("src/config.ts", h.file);
        assertEquals(1, h.line);
        assertTrue(h.excerpt.contains("…"));
        assertFalse(h.excerpt.contains(fakeSk()), "证据里的密钥必须打码");
    }

    @Test
    void findsAwsKeyInPropertiesFile(@TempDir Path root) throws Exception {
        write(root, "src/main/resources/application.properties",
                "aws.access.key=AKIA" + "Q7X9Z2M4P6R8T0V1" + "\n");
        List<SecretScanner.Hit> hits = SecretScanner.scan(new RepoContext(root));
        assertEquals(1, hits.size());
        assertEquals("AWS Access Key", hits.get(0).kind);
    }

    @Test
    void findsCredentialAssignment(@TempDir Path root) throws Exception {
        write(root, "deploy/settings.ini", "password = " + "Sup3r" + "S3cretPassw0rd" + "\n");
        List<SecretScanner.Hit> hits = SecretScanner.scan(new RepoContext(root));
        assertEquals(1, hits.size());
        assertEquals("deploy/settings.ini", hits.get(0).file);
    }

    @Test
    void placeholdersAndShortValuesAreNotHits(@TempDir Path root) throws Exception {
        write(root, "src/A.java", "String pwd = \"mysql\";\n"
                + "String example = \"sk-exampleexampleexampleexample\";\n"
                + "String type = \"application/json\";\n"
                + "String id = \"api_key=your_api_key_here\";\n");
        assertTrue(SecretScanner.scan(new RepoContext(root)).isEmpty());
    }

    @Test
    void skipsReleaseDistExamplesAndLockFiles(@TempDir Path root) throws Exception {
        String key = fakeSk();
        write(root, "release/dist/assets/app.js", "var k=\"" + key + "\";\n");
        write(root, "config/.env.example", "API_KEY=" + key + "\n");
        write(root, "package-lock.json", "{\"token\":\"" + key + "\"}\n");
        write(root, "src/app.min.js", "var k=\"" + key + "\";\n");
        assertTrue(SecretScanner.scan(new RepoContext(root)).isEmpty());
    }
}

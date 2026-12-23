package com.claimcheck.analyze;

import com.claimcheck.model.Project;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** 探针：用临时目录造一个迷你仓库，验证各探针的判定与证据 */
class ProbesTest {

    private static void write(Path root, String rel, String content) throws Exception {
        Path p = root.resolve(rel);
        Files.createDirectories(p.getParent());
        Files.writeString(p, content, StandardCharsets.UTF_8);
    }

    private static ProbeResult run(Path root, String ruleId, String key, String expected) {
        RepoContext ctx = new RepoContext(root);
        Project p = new Project();
        return Probes.run(ctx, p, new ClaimDraft(ruleId, key, "", 1, expected));
    }

    // ------------------------------------------------------------------ TECH

    @Test
    void techVersionMismatchIsRefuted(@TempDir Path root) throws Exception {
        write(root, "package.json", "{\"dependencies\":{\"vue\":\"^2.7.0\"}}");
        ProbeResult r = run(root, "TECH", "TECH:vue", "vue 3");
        assertEquals(ProbeResult.REFUTED, r.verdict);
        assertTrue(r.actual.contains("^2.7.0"));
    }

    @Test
    void techVersionMatchIsConfirmed(@TempDir Path root) throws Exception {
        write(root, "package.json", "{\"dependencies\":{\"vue\":\"^3.5.13\"}}");
        ProbeResult r = run(root, "TECH", "TECH:vue", "vue 3");
        assertEquals(ProbeResult.CONFIRMED, r.verdict);
    }

    @Test
    void pomVersionIsCompared(@TempDir Path root) throws Exception {
        write(root, "pom.xml", "<project><dependencies><dependency>"
                + "<groupId>jakarta.servlet</groupId><artifactId>jakarta.servlet-api</artifactId>"
                + "<version>6.0.0</version></dependency></dependencies></project>");
        assertEquals(ProbeResult.CONFIRMED, run(root, "TECH", "TECH:servlet", "servlet 6").verdict);
        assertEquals(ProbeResult.REFUTED, run(root, "TECH", "TECH:servlet", "servlet 5").verdict);
    }

    // ------------------------------------------------------------------ ROLE

    @Test
    void roleInCommentOnlyIsNotEvidence(@TempDir Path root) throws Exception {
        write(root, "src/A.java", "public class A {\n    // 只有 ADMIN 能看\n    /* VOLUNTEER 注释 */\n}\n");
        ProbeResult r = run(root, "ROLE", "ROLE:ADMIN", "ADMIN");
        assertEquals(ProbeResult.REFUTED, r.verdict);
    }

    @Test
    void roleInStringLiteralIsEvidence(@TempDir Path root) throws Exception {
        write(root, "src/User.java", "public class User {\n    public static final String ROLE_ADMIN = \"ADMIN\";\n}\n");
        ProbeResult r = run(root, "ROLE", "ROLE:ADMIN", "ADMIN");
        assertEquals(ProbeResult.CONFIRMED, r.verdict);
    }

    // ------------------------------------------------------------------ TREE

    @Test
    void treeExistingAndMissing(@TempDir Path root) throws Exception {
        write(root, "README.md", "x");
        Files.createDirectories(root.resolve("docs"));
        assertEquals(ProbeResult.CONFIRMED, run(root, "TREE", "TREE:readme.md", "README.md").verdict);
        assertEquals(ProbeResult.CONFIRMED, run(root, "TREE", "TREE:docs", "docs/").verdict);
        assertEquals(ProbeResult.REFUTED, run(root, "TREE", "TREE:reset-db.bat", "reset-db.bat").verdict);
    }

    // ------------------------------------------------------------- JAR_COUNT

    @Test
    void jarCountAndSize(@TempDir Path root) throws Exception {
        byte[] oneMb = new byte[1024 * 1024];
        Files.createDirectories(root.resolve("backend/lib"));
        Files.write(root.resolve("backend/lib/a.jar"), oneMb);
        Files.write(root.resolve("backend/lib/b.jar"), oneMb);
        assertEquals(ProbeResult.CONFIRMED, run(root, "JAR_COUNT", "JAR_COUNT", "2").verdict);
        assertEquals(ProbeResult.CONFIRMED, run(root, "JAR_COUNT", "JAR_COUNT", "2 / 2MB").verdict);
        // 数量对但体积差太多 → 证伪
        assertEquals(ProbeResult.REFUTED, run(root, "JAR_COUNT", "JAR_COUNT", "2 / 30MB").verdict);
        assertEquals(ProbeResult.REFUTED, run(root, "JAR_COUNT", "JAR_COUNT", "7").verdict);
    }

    // ------------------------------------------------------------ ENDPOINT

    @Test
    void endpointsFromAnnotations(@TempDir Path root) throws Exception {
        write(root, "src/A.java", "import org.springframework.web.bind.annotation.*;\n"
                + "@RestController\n"
                + "public class A {\n"
                + "    @GetMapping(\"/api/a\")\n"
                + "    public String a() { return \"\"; }\n"
                + "    @PostMapping(value = \"/api/b\")\n"
                + "    public String b() { return \"\"; }\n"
                + "    @GetMapping(ApiPaths.BASE)\n"
                + "    public String c() { return \"\"; }\n"
                + "}\n");
        write(root, "src/ApiPaths.java", "public class ApiPaths {\n    public static final String BASE = \"/api/c\";\n}\n");
        ProbeResult r = run(root, "ENDPOINT_COUNT", "ENDPOINT_COUNT", "3");
        assertEquals(ProbeResult.CONFIRMED, r.verdict);
        assertEquals(ProbeResult.REFUTED, run(root, "ENDPOINT_COUNT", "ENDPOINT_COUNT", "5").verdict);
    }

    @Test
    void servletRegistrationIsNotAnEndpointCount(@TempDir Path root) throws Exception {
        write(root, "src/A.java", "import jakarta.servlet.annotation.WebServlet;\n"
                + "@WebServlet(\"/api/*\")\npublic class A {}\n");
        ProbeResult r = run(root, "ENDPOINT_COUNT", "ENDPOINT_COUNT", "1");
        assertEquals(ProbeResult.UNSURE, r.verdict);
        assertTrue(String.valueOf(r.evidence.get(0).get("detail")).contains("@WebServlet"));
    }

    @Test
    void openapiSpecWins(@TempDir Path root) throws Exception {
        write(root, "docs/openapi.yaml", "openapi: 3.0.3\npaths:\n  /a:\n    get:\n      summary: x\n"
                + "  /b:\n    post:\n      summary: y\n    get:\n      summary: z\n");
        assertEquals(ProbeResult.CONFIRMED, run(root, "ENDPOINT_COUNT", "ENDPOINT_COUNT", "3").verdict);
        assertEquals(ProbeResult.REFUTED, run(root, "ENDPOINT_COUNT", "ENDPOINT_COUNT", "2").verdict);
    }

    // ----------------------------------------------------------- TABLE_COUNT

    @Test
    void tableCountWithInterval(@TempDir Path root) throws Exception {
        write(root, "sql/schema.sql", "CREATE TABLE a(id int);\nCREATE TABLE b(id int);\nCREATE TABLE b(id int);\n");
        assertEquals(ProbeResult.CONFIRMED, run(root, "TABLE_COUNT", "TABLE_COUNT", "2").verdict);
        assertEquals(ProbeResult.CONFIRMED, run(root, "TABLE_COUNT", "TABLE_COUNT", "1~3").verdict);
        assertEquals(ProbeResult.REFUTED, run(root, "TABLE_COUNT", "TABLE_COUNT", "5").verdict);
    }

    // ------------------------------------------------------------------ FILE

    @Test
    void gitIgnoredFileIsUnsureNotRefuted(@TempDir Path root) throws Exception {
        write(root, ".gitignore", "# 本地配置\nlocal.env.bat\n!keep.env.bat\n");
        assertEquals(ProbeResult.UNSURE, run(root, "FILE", "FILE:local.env.bat", "local.env.bat").verdict);
        assertEquals(ProbeResult.REFUTED, run(root, "FILE", "FILE:keep.env.bat", "keep.env.bat").verdict);
        write(root, "local.env.bat", "x");
        assertEquals(ProbeResult.CONFIRMED, run(root, "FILE", "FILE:local.env.bat", "local.env.bat").verdict);
    }

    // ------------------------------------------------------------- GITIGNORE

    @Test
    void gitIgnoreClaimConfirmedWhenRuleCovers(@TempDir Path root) throws Exception {
        write(root, ".gitignore", "# local\nbackend/src/main/resources/db.properties\n*.log\n");
        write(root, "backend/src/main/resources/db.properties", "x=1\n");
        ProbeResult r = run(root, "GITIGNORE", "GITIGNORE:db.properties", "db.properties");
        assertEquals(ProbeResult.CONFIRMED, r.verdict);
        // 工作区里的那个文件会被当证据附上
        assertTrue(r.evidence.stream().anyMatch(e -> "file".equals(e.get("kind"))));
    }

    @Test
    void gitIgnoreClaimRefutedWhenNoRuleOrNoGitignore(@TempDir Path root) throws Exception {
        ProbeResult noFile = run(root, "GITIGNORE", "GITIGNORE:.env", ".env");
        assertEquals(ProbeResult.REFUTED, noFile.verdict);

        write(root, ".gitignore", "*.log\n!keep.env\n");
        assertEquals(ProbeResult.CONFIRMED, run(root, "GITIGNORE", "GITIGNORE:debug.log", "debug.log").verdict);
        assertEquals(ProbeResult.REFUTED, run(root, "GITIGNORE", "GITIGNORE:local.env", "local.env").verdict);
    }

    @Test
    void secretsClaimChecksSecretLookingFiles(@TempDir Path root) throws Exception {
        write(root, ".gitignore", "*.log\n");
        write(root, ".env", "KEY=1\n");
        ProbeResult leaked = run(root, "GITIGNORE", "GITIGNORE:secrets", "secrets");
        assertEquals(ProbeResult.REFUTED, leaked.verdict);
        assertTrue(leaked.evidence.stream().anyMatch(e -> ".env".equals(e.get("path"))));

        write(root, ".gitignore", ".env\n*.log\n");
        assertEquals(ProbeResult.CONFIRMED, run(root, "GITIGNORE", "GITIGNORE:secrets", "secrets").verdict);
    }

    @Test
    void secretsClaimIgnoresExampleTemplates(@TempDir Path root) throws Exception {
        write(root, ".gitignore", "*.log\n");
        write(root, ".env.example", "KEY=\n");
        assertEquals(ProbeResult.CONFIRMED, run(root, "GITIGNORE", "GITIGNORE:secrets", "secrets").verdict);
    }

    // ------------------------------------------------------------- CONFLICT

    @Test
    void conflictIsAlwaysUnsure() {
        ProbeResult r = run(Path.of("."), "CONFLICT", "CONFLICT:TABLE_COUNT", "第 1 行写 3；本处写 5");
        assertEquals(ProbeResult.UNSURE, r.verdict);
    }
}

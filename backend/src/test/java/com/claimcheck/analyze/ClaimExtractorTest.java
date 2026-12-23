package com.claimcheck.analyze;

import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.stream.Collectors;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** 抽取规则：排除规则、数量规格、TREE 目录树、CONFLICT 文档内矛盾、TECH 主版本 */
class ClaimExtractorTest {

    private static List<ClaimDraft> ex(String text) {
        return ClaimExtractor.extract(text, null);
    }

    private static List<ClaimDraft> byRule(List<ClaimDraft> ds, String rule) {
        return ds.stream().filter(d -> d.ruleId.equals(rule)).collect(Collectors.toList());
    }

    private static ClaimDraft first(List<ClaimDraft> ds, String key) {
        return ds.stream().filter(d -> d.claimKey.equals(key)).findFirst().orElse(null);
    }

    // ---------------------------------------------------------------- 排除规则

    @Test
    void quotedExampleIsNotAClaim() {
        // 「607 个 jar」是引用/举例，不是本仓库的声明
        List<ClaimDraft> ds = ex("> 文档里的「607 个 jar」「45 个接口」有多少是真的？\n");
        assertTrue(byRule(ds, "JAR_COUNT").isEmpty());
        assertTrue(byRule(ds, "ENDPOINT_COUNT").isEmpty());
    }

    @Test
    void ignoreLineAndIgnoreBlock() {
        String text = "共 5 张表\n"
                + "<!-- claimcheck:ignore-line --> 示例 9 张表\n"
                + "<!-- claimcheck:ignore-start -->\n 示例 8 张表\n<!-- claimcheck:ignore-end -->\n";
        List<ClaimDraft> ds = ex(text);
        assertEquals(1, byRule(ds, "TABLE_COUNT").size());
        assertEquals("5", byRule(ds, "TABLE_COUNT").get(0).expected);
    }

    @Test
    void questionIsSkipped() {
        assertTrue(byRule(ex("支持 45 个接口吗？\n"), "ENDPOINT_COUNT").isEmpty());
        assertTrue(byRule(ex("Does it have 45 个接口?\n"), "ENDPOINT_COUNT").isEmpty());
    }

    @Test
    void buildOutputAndExternalToolFilesAreSkipped() {
        List<ClaimDraft> ds = ex("target/app.jar\nnode_modules/vite/client.mjs\nstartup.bat\nsrc/main/App.java\n");
        assertEquals(1, byRule(ds, "FILE").size());
        assertEquals("src/main/App.java", byRule(ds, "FILE").get(0).expected);
    }

    // ---------------------------------------------------------------- 数量规格

    @Test
    void chineseNumeralsAndApproxWords() {
        assertEquals("6", first(ex("六张表\n"), "TABLE_COUNT").expected);
        assertEquals("12", first(ex("十二张数据表\n"), "TABLE_COUNT").expected);
        assertEquals("约 20", first(ex("约 20 个接口\n"), "ENDPOINT_COUNT").expected);
        assertEquals("≥ 30", first(ex("超过 30 条事件\n"), "DATA_COUNT:event").expected);
        assertEquals("≤ 8", first(ex("不到 8 名志愿者\n"), "DATA_COUNT:volunteer").expected);
        assertEquals("5~6", first(ex("5~6 张表\n"), "TABLE_COUNT").expected);
    }

    @Test
    void singleOneIsNotTreatedAsCount() {
        // “一只猫被抓去绝育”是叙述，不是“1 只猫”的总量声明
        assertTrue(byRule(ex("一只猫被抓去绝育后忘了放归\n"), "DATA_COUNT").isEmpty());
    }

    @Test
    void instanceCountIsNotATotalClaim() {
        // “删一只有 3 条事件的猫”是实例描述，不当总量声明，也不会和“41 条事件”构成矛盾
        List<ClaimDraft> ds = ex("灌完后：15 只猫 / 41 条事件\n列表里删一只有 3 条事件的猫\n");
        assertEquals("41", first(ds, "DATA_COUNT:event").expected);
        assertTrue(byRule(ds, "CONFLICT").isEmpty());
    }

    @Test
    void jarCountCapturesSize() {
        ClaimDraft d = first(ex("离线 Maven 仓库（607 个 jar / 23MB）\n"), "JAR_COUNT");
        assertEquals("607 / 23MB", d.expected);
    }

    // ---------------------------------------------------------------- TREE

    @Test
    void treeResolvesNestedPathsByIndent() {
        String text = "```\n"
                + "tnr-system/\n"
                + "├── backend/\n"
                + "│   ├── pom.xml\n"
                + "│   └── src/\n"
                + "└── README.md\n"
                + "```\n";
        List<ClaimDraft> tree = byRule(ClaimExtractor.extract(text, "tnr-system"), "TREE");
        List<String> paths = tree.stream().map(d -> d.expected).collect(Collectors.toList());
        assertEquals(List.of("backend/", "backend/pom.xml", "backend/src/", "README.md"), paths);
    }

    @Test
    void treeAcceptsTwoSpaceIndent() {
        String text = "```\n"
                + "src/\n"
                + "├── main.ts\n"
                + "└── renderer/\n"
                + "  ├── theme.css\n"
                + "  └── overlay/\n"
                + "    └── wheel.ts\n"
                + "```\n";
        List<ClaimDraft> tree = byRule(ClaimExtractor.extract(text, "demo"), "TREE");
        List<String> paths = tree.stream().map(d -> d.expected).collect(Collectors.toList());
        assertEquals(List.of("src/main.ts", "src/renderer/", "src/renderer/theme.css",
                "src/renderer/overlay/", "src/renderer/overlay/wheel.ts"), paths);
    }

    @Test
    void treeRootSameAsRepoIsDropped() {
        String text = "```\nclaimcheck/\n├── README.md\n```\n";
        List<ClaimDraft> tree = byRule(ClaimExtractor.extract(text, "claimcheck"), "TREE");
        assertEquals(1, tree.size());
        assertEquals("README.md", tree.get(0).expected);
    }

    // ---------------------------------------------------------------- CONFLICT

    @Test
    void conflictingCountsInSameDocProduceConflictClaim() {
        List<ClaimDraft> ds = ex("共 45 个接口\nMock 层验证了 34 个接口\n");
        List<ClaimDraft> conflicts = byRule(ds, "CONFLICT");
        assertEquals(1, conflicts.size());
        assertEquals("CONFLICT:ENDPOINT_COUNT", conflicts.get(0).claimKey);
        assertTrue(conflicts.get(0).expected.contains("45") && conflicts.get(0).expected.contains("34"));
    }

    @Test
    void sameValueTwiceIsNotAConflict() {
        assertTrue(byRule(ex("共 5 张表\n再说一次 5 张表\n"), "CONFLICT").isEmpty());
    }

    // ---------------------------------------------------------------- TECH

    @Test
    void techCapturesMajorVersion() {
        assertEquals("vue 3", first(ex("技术栈：Vue 3 + Element Plus\n"), "TECH:vue").expected);
        assertEquals("mysql 8", first(ex("MySQL 8/9\n"), "TECH:mysql").expected);
        assertEquals("servlet 6", first(ex("Jakarta Servlet 6\n"), "TECH:servlet").expected);
        assertEquals("element-plus", first(ex("Element Plus\n"), "TECH:element-plus").expected);
    }

    @Test
    void dockerWordBoundary() {
        // 规则说明表里的 “Dockerfile” 不应被当成 Docker 依赖声明
        assertTrue(byRule(ex("数据源是 package.json / pom.xml / Dockerfile\n"), "TECH").stream()
                .noneMatch(d -> d.claimKey.equals("TECH:docker")));
        assertEquals("docker", first(ex("用 Docker 部署\n"), "TECH:docker").expected);
    }

    // ---------------------------------------------------------------- 角色

    @Test
    void roleTokenNeedsBoundaryAndIsNotAStopWord() {
        List<ClaimDraft> ds = ex("角色：ADMIN、ZONE_ADMIN、VOLUNTEER；API 不算角色\n");
        List<String> keys = byRule(ds, "ROLE").stream().map(d -> d.claimKey).collect(Collectors.toList());
        assertTrue(keys.contains("ROLE:ADMIN"));
        assertTrue(keys.contains("ROLE:ZONE_ADMIN"));
        assertTrue(keys.contains("ROLE:VOLUNTEER"));
        assertFalse(keys.contains("ROLE:API"));
    }

    // --------------------------------------------------------------- GITIGNORE

    @Test
    void gitignoreClaimExtractsFileName() {
        List<ClaimDraft> ds = ex("改 `db.properties` 里的密码（该文件已被 `.gitignore` 忽略）\n");
        List<ClaimDraft> g = byRule(ds, "GITIGNORE");
        assertEquals(1, g.size());
        assertEquals("GITIGNORE:db.properties", g.get(0).claimKey);
        assertEquals("db.properties", g.get(0).expected);
    }

    @Test
    void gitignoreClaimSkipsDirectoryWithoutExtension() {
        List<ClaimDraft> ds = ex("离线仓库 `backend/lib/` 已被 gitignore，不随仓库分发\n");
        List<ClaimDraft> g = byRule(ds, "GITIGNORE");
        assertEquals(1, g.size());
        assertEquals("backend/lib", g.get(0).expected);
    }

    @Test
    void gitignoreClaimIgnoredInsideCodeFence() {
        String text = "```\n└── .gitignore 忽略 db.properties\n```\n";
        assertTrue(byRule(ex(text), "GITIGNORE").isEmpty());
    }

    @Test
    void secretPhraseBecomesSecretsClaim() {
        List<ClaimDraft> ds = ex("**密钥不进仓库**：只提交 `.example` 模板\n");
        List<ClaimDraft> g = byRule(ds, "GITIGNORE");
        assertTrue(g.stream().anyMatch(x -> x.claimKey.equals("GITIGNORE:secrets")));
    }
}

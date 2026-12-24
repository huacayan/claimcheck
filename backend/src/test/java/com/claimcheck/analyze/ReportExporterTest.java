package com.claimcheck.analyze;

import com.claimcheck.model.Adjudication;
import com.claimcheck.model.CheckRun;
import com.claimcheck.model.Claim;
import com.claimcheck.model.Project;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertTrue;

/** 报告导出（JSON / HTML）与词表配置加载 */
class ReportExporterTest {

    private static CheckRun run() {
        CheckRun r = new CheckRun();
        r.runId = 7L;
        r.projectId = 1L;
        r.projectName = "demo-repo";
        r.docPath = "README.md";
        r.docChars = 929;
        r.total = 2;
        r.confirmed = 1;
        r.refuted = 1;
        r.unsure = 0;
        r.durationMs = 88;
        r.createdAt = "2026-12-24 11:00:00";
        r.isBaseline = true;
        return r;
    }

    private static Claim claim() {
        Claim c = new Claim();
        c.claimId = 1L;
        c.runId = 7L;
        c.claimKey = "TABLE_COUNT";
        c.ruleId = "TABLE_COUNT";
        c.claimText = "4 张表 <script>alert(1)</script>";
        c.docLine = 34;
        c.expected = "4";
        c.actual = "3 张";
        c.verdict = ProbeResult.REFUTED;
        Claim.Evidence e = new Claim.Evidence();
        e.kind = "file";
        e.path = "sql/schema.sql";
        e.line = 1;
        e.excerpt = "CREATE TABLE a";
        e.detail = "CREATE TABLE a";
        c.evidence = new ArrayList<>(List.of(e));
        Adjudication a = new Adjudication();
        a.decision = "FIX_DOC";
        a.note = "改文档";
        a.createdAt = "2026-12-24 11:01:00";
        c.adjudications = new ArrayList<>(List.of(a));
        return c;
    }

    @Test
    void jsonExportContainsRunAndClaims() {
        String json = ReportExporter.toJson(run(), null, List.of(claim()));
        assertTrue(json.contains("\"tool\": \"ClaimCheck\""));
        assertTrue(json.contains("\"runId\": 7"));
        assertTrue(json.contains("\"verdict\": \"REFUTED\""));
        assertTrue(json.contains("\"claimKey\": \"TABLE_COUNT\""));
    }

    @Test
    void htmlExportEscapesAndListsEverything() {
        Project p = new Project();
        p.projectId = 1L;
        p.name = "demo-repo";
        p.repoPath = "C:/demo";
        String html = ReportExporter.toHtml(run(), p, List.of(claim()));
        assertTrue(html.startsWith("<!doctype html>"));
        assertTrue(html.contains("demo-repo"));
        assertTrue(html.contains("证伪"));
        assertTrue(html.contains("sql/schema.sql"));
        assertTrue(html.contains("改文档"));
        assertTrue(html.contains("&lt;script&gt;alert(1)&lt;/script&gt;"), "HTML 必须转义");
        assertTrue(!html.contains("<script>alert(1)</script>"), "原文不能以脚本形式注入");
    }

    @Test
    void vocabLoadedFromResource() {
        RuleVocab v = RuleVocab.get();
        assertTrue(v.errors.isEmpty(), "词表配置加载错误：" + v.errors);
        assertTrue(v.tech.containsKey("vue"));
        assertTrue(v.tech.containsKey("servlet"));
        assertTrue(v.nounOfWord.containsKey("猫咪"));
        assertTrue(v.roleHints.contains("ADMIN"));
    }
}

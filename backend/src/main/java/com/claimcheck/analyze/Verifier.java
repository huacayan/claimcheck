package com.claimcheck.analyze;

import com.claimcheck.common.BizException;
import com.claimcheck.common.JsonUtil;
import com.claimcheck.dao.ClaimDao;
import com.claimcheck.dao.RunDao;
import com.claimcheck.model.CheckRun;
import com.claimcheck.model.Claim;
import com.claimcheck.model.Project;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.List;

/** 一次核验：读文档 → 抽声明 → 逐条跑探针 → 落库 → 出汇总 */
public final class Verifier {

    private Verifier() { }

    public static CheckRun verify(Project project) throws Exception {
        if (project == null) throw new BizException(404, "项目不存在");
        Path root = Paths.get(project.repoPath);
        if (!Files.isDirectory(root)) throw new BizException(400, "仓库路径不存在：" + project.repoPath);

        // 文档路径支持多个（逗号 / 顿号 / 分号 / 换行分隔）：README.md, AGENTS.md, docs/design.md
        List<String> rels = parseDocs(project.docPath);
        if (rels.isEmpty()) rels.add("README.md");
        List<String> present = new ArrayList<>();
        for (String r : rels) {
            if (Files.isRegularFile(root.resolve(r))) present.add(r);
        }
        // 没 README 不死路：文档路径是默认值（或留空）时，自动换到 AGENTS.md / docs/*.md 等候选
        boolean isDefault = project.docPath == null || project.docPath.isBlank()
                || (rels.size() == 1 && rels.get(0).equalsIgnoreCase("README.md"));
        if (present.isEmpty() && isDefault) {
            String alt = RepoInspector.detectDoc(root);
            if (alt != null && !alt.isBlank()) present.add(alt.replace('\\', '/'));
        }
        if (present.isEmpty()) {
            String hint = RepoInspector.detectDoc(root);
            String asked = rels.size() == 1 ? rels.get(0) : String.join(", ", rels);
            if (hint != null && !hint.isBlank()) {
                throw new BizException(400, "文档不存在：" + asked + "（仓库里可用的候选：" + hint + "）");
            }
            throw new BizException(400, "仓库里没有可核验的 Markdown 文档（README.md / AGENTS.md / docs/*.md 都没找到）：" + asked);
        }

        long t0 = System.currentTimeMillis();
        String repoRootName = root.getFileName() == null ? null : root.getFileName().toString();
        boolean multi = present.size() > 1;
        StringBuilder all = new StringBuilder();
        int totalChars = 0;
        List<ClaimDraft> drafts = new ArrayList<>();
        for (String r : present) {
            String text;
            try {
                text = new String(Files.readAllBytes(root.resolve(r)), StandardCharsets.UTF_8);
            } catch (Exception e) {
                throw new BizException(400, "文档读取失败：" + r + "：" + e.getMessage());
            }
            all.append(text).append('\n');
            totalChars += text.length();
            for (ClaimDraft d : ClaimExtractor.extract(text, repoRootName)) {
                // 多文档时 claim_key 前加文档路径，避免不同文档的同名声明撞在同一个 key 上
                drafts.add(multi
                        ? new ClaimDraft(d.ruleId, r + "#" + d.claimKey, d.claimText, d.docLine, d.expected)
                        : d);
            }
        }
        RepoContext ctx = new RepoContext(root);
        RunDao runDao = new RunDao();
        ClaimDao claimDao = new ClaimDao();

        CheckRun run = new CheckRun();
        run.projectId = project.projectId;
        run.docPath = String.join(", ", present);
        run.docSha256 = sha256(all.toString());
        run.docChars = totalChars;
        long runId = runDao.insert(run);

        int confirmed = 0, refuted = 0, unsure = 0;
        for (ClaimDraft d : drafts) {
            ProbeResult r = Probes.run(ctx, project, d);
            Claim c = new Claim();
            c.runId = runId;
            c.claimKey = d.claimKey;
            c.ruleId = d.ruleId;
            c.claimText = d.claimText;
            c.docLine = d.docLine;
            c.docPath = multi
                    ? d.claimKey.substring(0, d.claimKey.indexOf('#'))
                    : present.get(0);
            c.expected = d.expected;
            c.actual = r.actual;
            c.verdict = r.verdict;
            c.evidenceJson = JsonUtil.GSON.toJson(r.evidence);
            claimDao.insert(c);
            if (ProbeResult.CONFIRMED.equals(r.verdict)) confirmed++;
            else if (ProbeResult.REFUTED.equals(r.verdict)) refuted++;
            else unsure++;
        }

        // 内置检查（不依赖文档声明）：仓库里的疑似密钥 / 凭据（只看常见前缀与赋值模式，片段打码）
        ProbeResult sec = secretScan(ctx);
        Claim sc = new Claim();
        sc.runId = runId;
        sc.claimKey = "SECRET_SCAN:repo";
        sc.ruleId = "SECRET_SCAN";
        sc.claimText = "（内置检查）仓库里没有疑似密钥 / 凭据泄漏";
        sc.docLine = null;
        sc.docPath = null;
        sc.expected = "0 处";
        sc.actual = sec.actual;
        sc.verdict = sec.verdict;
        sc.evidenceJson = JsonUtil.GSON.toJson(sec.evidence);
        claimDao.insert(sc);
        if (ProbeResult.CONFIRMED.equals(sec.verdict)) confirmed++;
        else if (ProbeResult.REFUTED.equals(sec.verdict)) refuted++;
        int total = drafts.size() + 1;

        runDao.finish(runId, total, confirmed, refuted, unsure, (int) (System.currentTimeMillis() - t0));
        return runDao.find(runId);
    }

    /** 文档路径解析：支持逗号 / 顿号 / 分号 / 换行分隔的多个文档 */
    static List<String> parseDocs(String docPath) {
        List<String> out = new ArrayList<>();
        if (docPath == null) return out;
        for (String part : docPath.split("[,，;；\\n]") ) {
            String r = part.trim().replace('\\', '/');
            while (r.startsWith("./")) r = r.substring(2);
            if (!r.isEmpty() && !out.contains(r)) out.add(r);
        }
        return out;
    }

    /** 密钥内容扫描：命中即证伪并附打码后的 文件:行号 证据 */
    private static ProbeResult secretScan(RepoContext ctx) {
        List<SecretScanner.Hit> hits = SecretScanner.scan(ctx);
        if (hits.isEmpty()) {
            return ProbeResult.confirmed("未发现")
                    .ev("probe", null, null, null,
                            "按常见密钥前缀（sk- / AKIA / ghp_ / xoxb- / AIza 等）与凭据赋值模式扫了一遍文本文件，没有命中");
        }
        String actual = hits.size() + " 处" + (hits.size() >= SecretScanner.MAX_HITS ? "（只列前 " + SecretScanner.MAX_HITS + " 处，可能已截断）" : "");
        ProbeResult r = ProbeResult.refuted(actual);
        r.ev("probe", null, null, null,
                "发现疑似密钥 / 凭据（片段已打码，只留前 4 后 4）：共 " + hits.size() + " 处"
                        + (hits.size() >= SecretScanner.MAX_HITS ? "（已达上限，可能还有更多）" : ""));
        for (SecretScanner.Hit h : hits) {
            r.ev("file", h.file, h.line, h.excerpt, h.kind);
        }
        return r;
    }

    private static String sha256(String s) throws Exception {
        MessageDigest md = MessageDigest.getInstance("SHA-256");
        byte[] dig = md.digest(s.getBytes(StandardCharsets.UTF_8));
        StringBuilder sb = new StringBuilder();
        for (byte b : dig) sb.append(String.format("%02x", b));
        return sb.toString();
    }
}

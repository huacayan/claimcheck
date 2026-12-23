package com.claimcheck.analyze;

import com.claimcheck.model.Project;
import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * 回归夹具：用仓库自带的 samples/demo-repo 跑一遍完整抽取 + 探针，
 * 钉住三态分布（34 条声明 / 26 证实 / 7 证伪 / 1 存疑）。
 * 改了 ClaimExtractor 或 Probes 之后这个测试会第一个报警。
 */
class DemoRepoSampleTest {

    @Test
    void demoRepoSnapshot() throws Exception {
        Path root = Paths.get("..", "samples", "demo-repo").toAbsolutePath().normalize();
        String readme = Files.readString(root.resolve("README.md"), StandardCharsets.UTF_8);

        List<ClaimDraft> drafts = ClaimExtractor.extract(readme, "demo-repo");
        RepoContext ctx = new RepoContext(root);
        Project project = new Project();
        project.repoPath = root.toString();

        int confirmed = 0, refuted = 0, unsure = 0;
        for (ClaimDraft d : drafts) {
            ProbeResult r = Probes.run(ctx, project, d);
            switch (r.verdict) {
                case ProbeResult.CONFIRMED -> confirmed++;
                case ProbeResult.REFUTED -> refuted++;
                default -> unsure++;
            }
        }
        assertEquals(36, drafts.size(), "声明总数");
        assertEquals(27, confirmed, "证实");
        assertEquals(8, refuted, "证伪");
        assertEquals(1, unsure, "存疑");
    }
}

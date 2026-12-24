package com.claimcheck.analyze;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** 多文档核验：文档路径可以写多个，用逗号 / 顿号 / 分号 / 换行分隔 */
class VerifierDocsTest {

    @Test
    void singleDoc() {
        assertEquals(List.of("README.md"), Verifier.parseDocs("README.md"));
    }

    @Test
    void multipleDocsWithMixedSeparators() {
        assertEquals(List.of("README.md", "AGENTS.md", "docs/design.md"),
                Verifier.parseDocs("README.md, AGENTS.md，docs/design.md"));
        assertEquals(List.of("docs/a.md", "docs/b.md"), Verifier.parseDocs("docs\\a.md; docs/b.md"));
        assertEquals(List.of("a.md", "b.md"), Verifier.parseDocs("a.md\nb.md"));
    }

    @Test
    void trimsBlankAndDuplicates() {
        assertEquals(List.of("README.md"), Verifier.parseDocs(" ./README.md , , README.md "));
    }

    @Test
    void emptyInputGivesEmptyList() {
        assertTrue(Verifier.parseDocs(null).isEmpty());
        assertTrue(Verifier.parseDocs("  ").isEmpty());
    }
}

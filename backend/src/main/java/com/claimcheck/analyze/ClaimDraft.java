package com.claimcheck.analyze;

/** 从文档里抽出来的一条候选声明（还没核验） */
public class ClaimDraft {
    public String ruleId;
    public String claimKey;
    public String claimText;
    public int docLine;
    public String expected;

    public ClaimDraft(String ruleId, String claimKey, String claimText, int docLine, String expected) {
        this.ruleId = ruleId;
        this.claimKey = claimKey;
        this.claimText = claimText;
        this.docLine = docLine;
        this.expected = expected;
    }
}

package com.claimcheck.model;

import java.util.List;

/** 一条声明及核验结论 */
public class Claim {
    public Long claimId;
    public Long runId;
    public String claimKey;
    public String ruleId;
    public String claimText;
    public Integer docLine;
    public String expected;
    public String actual;
    public String verdict;
    public String evidenceJson;
    /** 服务端反序列化后的证据数组，直接给前端用 */
    public List<Evidence> evidence;
    public List<Adjudication> adjudications;
    /** 这条声明来自哪份文档（多文档核验时用；单文档时等于 run 的 docPath） */
    public String docPath;

    public static class Evidence {
        public String kind;
        public String path;
        public Integer line;
        public String excerpt;
        public String detail;
    }
}

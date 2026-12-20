package com.claimcheck.model;

/** 一次核验运行 */
public class CheckRun {
    public Long runId;
    public Long projectId;
    public String projectName;
    public String docPath;
    public String docSha256;
    public Integer docChars;
    public Integer total;
    public Integer confirmed;
    public Integer refuted;
    public Integer unsure;
    public Integer durationMs;
    public String createdAt;
    /** 所属项目当前锁定的基线（用于前端显示「是否为基线」） */
    public Long baselineRunId;
    public Boolean isBaseline;
}

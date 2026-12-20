package com.claimcheck.model;

/** 核验项目：一个本地仓库 + 一份待核验文档 */
public class Project {
    public Long projectId;
    public String name;
    public String repoPath;
    public String docPath;
    public String dbUrl;
    public String dbUser;
    public String dbPassword;
    public Boolean hasDb;
    public Long baselineRunId;
    public String createdAt;
    public String updatedAt;
    /** 最近一次核验的摘要（不落表，查询时拼上） */
    public CheckRun lastRun;
}

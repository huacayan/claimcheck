package com.claimcheck.model;

/** 人工裁决：FIX_DOC 改文档 / FIX_CODE 补代码 / ACCEPT 接受现状 / CONFIRM 确认为真 */
public class Adjudication {
    public Long adjId;
    public Long claimId;
    public String decision;
    public String note;
    public String createdAt;
}

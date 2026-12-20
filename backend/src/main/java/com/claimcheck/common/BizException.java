package com.claimcheck.common;

/** 业务异常：带 HTTP 风格的 code 和给用户看的中文消息 */
public class BizException extends RuntimeException {
    private final int code;

    public BizException(int code, String message) {
        super(message);
        this.code = code;
    }

    public BizException(String message) { this(400, message); }

    public int getCode() { return code; }
}

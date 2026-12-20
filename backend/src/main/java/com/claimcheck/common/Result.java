package com.claimcheck.common;

/** 统一响应体：{code, msg, data}，code=0 成功，400 参数错误，404 不存在，500 内部错误 */
public class Result {
    private int code;
    private String msg;
    private Object data;

    public Result(int code, String msg, Object data) {
        this.code = code;
        this.msg = msg;
        this.data = data;
    }

    public static Result ok(Object data) { return new Result(0, "ok", data); }
    public static Result ok() { return new Result(0, "ok", null); }
    public static Result fail(int code, String msg) { return new Result(code, msg, null); }

    public int getCode() { return code; }
    public String getMsg() { return msg; }
    public Object getData() { return data; }
}

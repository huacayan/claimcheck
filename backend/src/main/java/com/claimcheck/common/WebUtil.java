package com.claimcheck.common;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;

import java.io.BufferedReader;
import java.io.IOException;
import java.util.LinkedHashMap;
import java.util.Map;

public final class WebUtil {
    private WebUtil() {}

    public static void writeJson(HttpServletResponse resp, Object body) throws IOException {
        resp.setContentType("application/json;charset=UTF-8");
        resp.getWriter().write(JsonUtil.GSON.toJson(body));
    }

    public static void ok(HttpServletResponse resp, Object data) throws IOException {
        writeJson(resp, Result.ok(data));
    }

    public static void fail(HttpServletResponse resp, int code, String msg) throws IOException {
        writeJson(resp, Result.fail(code, msg));
    }

    public static String body(HttpServletRequest req) throws IOException {
        StringBuilder sb = new StringBuilder();
        try (BufferedReader r = req.getReader()) {
            char[] buf = new char[4096];
            int n;
            while ((n = r.read(buf)) > 0) sb.append(buf, 0, n);
        }
        return sb.toString();
    }

    @SuppressWarnings("unchecked")
    public static Map<String, Object> bodyMap(HttpServletRequest req) throws IOException {
        String s = body(req);
        if (s == null || s.isBlank()) return new LinkedHashMap<>();
        Map<String, Object> m = JsonUtil.GSON.fromJson(s, LinkedHashMap.class);
        return m == null ? new LinkedHashMap<>() : m;
    }

    public static String str(Map<String, Object> m, String k) {
        Object v = m.get(k);
        return v == null ? null : String.valueOf(v);
    }

    public static String strOr(Map<String, Object> m, String k, String def) {
        String v = str(m, k);
        return (v == null || v.isBlank()) ? def : v.trim();
    }

    /** pathInfo 拆段："/1/run" → ["1","run"] */
    public static String[] segments(HttpServletRequest req) {
        String p = req.getPathInfo();
        if (p == null) return new String[0];
        p = p.replaceAll("^/+", "").replaceAll("/+$", "");
        if (p.isEmpty()) return new String[0];
        return p.split("/+");
    }

    public static long parseId(String s, String what) {
        try {
            return Long.parseLong(s);
        } catch (Exception e) {
            throw new BizException(400, "非法的" + what + "：" + s);
        }
    }
}

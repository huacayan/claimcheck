package com.claimcheck.analyze;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 数量型声明的「预期值规格」：精确值 / 约数 / 区间 / 下界 / 上界。
 * 抽取时把文档里的写法规范成 text（如 "607"、"约 20"、"5~6"、"≥ 20"、"≤ 20"），
 * 探针拿它和实际值比较，命中区间即证实。
 */
public final class NumSpec {

    public final int lo;
    public final int hi;
    public final String text;

    private NumSpec(int lo, int hi, String text) {
        this.lo = lo;
        this.hi = hi;
        this.text = text;
    }

    public boolean matches(int v) {
        return v >= lo && v <= hi;
    }

    /** 两个规格的取值范围是否完全不相交（完全不相交才算「矛盾」） */
    public boolean conflictsWith(NumSpec o) {
        return hi < o.lo || o.hi < lo;
    }

    private static final Pattern PLAIN = Pattern.compile("^\\d+$");

    /** 解析规范文本；解析不出返回 null */
    public static NumSpec parse(String s) {
        if (s == null) return null;
        String t = s.trim();
        if (t.isEmpty()) return null;
        // JAR_COUNT 可能带体积："607 / 23MB"，数量比较只看前半段
        int slash = t.indexOf(" / ");
        if (slash > 0) t = t.substring(0, slash).trim();

        if (t.startsWith("约")) {
            Integer n = intOf(t.substring(1));
            if (n == null) return null;
            int tol = Math.max(1, (int) Math.round(n * 0.2));
            return new NumSpec(Math.max(0, n - tol), n + tol, s.trim());
        }
        if (t.startsWith("≥")) {
            Integer n = intOf(t.substring(1));
            return n == null ? null : new NumSpec(n, Integer.MAX_VALUE, s.trim());
        }
        if (t.startsWith("≤")) {
            Integer n = intOf(t.substring(1));
            return n == null ? null : new NumSpec(0, n, s.trim());
        }
        int tilde = t.indexOf('~');
        if (tilde > 0) {
            Integer a = intOf(t.substring(0, tilde));
            Integer b = intOf(t.substring(tilde + 1));
            if (a == null || b == null) return null;
            return new NumSpec(Math.min(a, b), Math.max(a, b), s.trim());
        }
        Integer n = intOf(t);
        return n == null ? null : new NumSpec(n, n, s.trim());
    }

    private static Integer intOf(String s) {
        if (s == null) return null;
        s = s.trim();
        if (PLAIN.matcher(s).matches()) {
            try { return Integer.parseInt(s); } catch (Exception e) { return null; }
        }
        return null;
    }
}

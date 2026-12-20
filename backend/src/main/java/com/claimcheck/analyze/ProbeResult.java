package com.claimcheck.analyze;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** 探针执行结果 */
public class ProbeResult {
    public static final String CONFIRMED = "CONFIRMED";
    public static final String REFUTED = "REFUTED";
    public static final String UNSURE = "UNSURE";

    public String verdict;
    public String actual;
    public List<Map<String, Object>> evidence = new ArrayList<>();

    public static ProbeResult confirmed(String actual) { return make(CONFIRMED, actual); }
    public static ProbeResult refuted(String actual) { return make(REFUTED, actual); }
    public static ProbeResult unsure(String actual) { return make(UNSURE, actual); }

    private static ProbeResult make(String verdict, String actual) {
        ProbeResult r = new ProbeResult();
        r.verdict = verdict;
        r.actual = actual;
        return r;
    }

    public ProbeResult ev(String kind, String path, Integer line, String excerpt, String detail) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("kind", kind);
        if (path != null) m.put("path", path);
        if (line != null) m.put("line", line);
        if (excerpt != null) m.put("excerpt", excerpt);
        if (detail != null) m.put("detail", detail);
        evidence.add(m);
        return this;
    }
}

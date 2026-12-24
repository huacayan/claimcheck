package com.claimcheck.dao;

import com.claimcheck.common.DbUtil;
import com.claimcheck.common.JsonUtil;
import com.claimcheck.model.Adjudication;
import com.claimcheck.model.Claim;
import com.google.gson.reflect.TypeToken;

import java.lang.reflect.Type;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

public class ClaimDao {

    private static final Type EVIDENCE_LIST = new TypeToken<List<Claim.Evidence>>() { }.getType();

    private static Claim map(ResultSet rs) throws SQLException {
        Claim c = new Claim();
        c.claimId = rs.getLong("claim_id");
        c.runId = rs.getLong("run_id");
        c.claimKey = rs.getString("claim_key");
        c.ruleId = rs.getString("rule_id");
        c.claimText = rs.getString("claim_text");
        int line = rs.getInt("doc_line");
        c.docLine = rs.wasNull() ? null : line;
        try { c.docPath = rs.getString("doc_path"); } catch (Exception ignored) { }   // 旧库没这列也能读
        c.expected = rs.getString("expected");
        c.actual = rs.getString("actual");
        c.verdict = rs.getString("verdict");
        c.evidenceJson = rs.getString("evidence_json");
        try {
            c.evidence = c.evidenceJson == null ? new ArrayList<>()
                    : JsonUtil.GSON.fromJson(c.evidenceJson, EVIDENCE_LIST);
        } catch (Exception e) {
            c.evidence = new ArrayList<>();
        }
        return c;
    }

    public long insert(Claim c) throws SQLException {
        String sql = "INSERT INTO claim(run_id, claim_key, rule_id, claim_text, doc_line, doc_path, expected, actual, verdict, evidence_json) VALUES(?,?,?,?,?,?,?,?,?,?)";
        try (Connection conn = DbUtil.getConnection();
             PreparedStatement ps = conn.prepareStatement(sql, Statement.RETURN_GENERATED_KEYS)) {
            ps.setLong(1, c.runId);
            ps.setString(2, c.claimKey);
            ps.setString(3, c.ruleId);
            ps.setString(4, c.claimText);
            if (c.docLine == null) ps.setNull(5, java.sql.Types.INTEGER);
            else ps.setInt(5, c.docLine);
            ps.setString(6, c.docPath);
            ps.setString(7, c.expected);
            ps.setString(8, c.actual);
            ps.setString(9, c.verdict);
            ps.setString(10, c.evidenceJson);
            ps.executeUpdate();
            try (ResultSet k = ps.getGeneratedKeys()) {
                k.next();
                return k.getLong(1);
            }
        }
    }

    public Claim find(long claimId) throws SQLException {
        String sql = "SELECT * FROM claim WHERE claim_id = ?";
        try (Connection c = DbUtil.getConnection();
             PreparedStatement ps = c.prepareStatement(sql)) {
            ps.setLong(1, claimId);
            try (ResultSet rs = ps.executeQuery()) {
                return rs.next() ? map(rs) : null;
            }
        }
    }

    /** 某次运行的全部声明，带证据与人工裁决 */
    public List<Claim> listByRun(long runId) throws SQLException {
        String sql = "SELECT * FROM claim WHERE run_id = ? ORDER BY claim_id";
        Map<Long, List<Adjudication>> adjMap = new HashMap<>();
        String adjSql = "SELECT a.*, cl.run_id FROM adjudication a JOIN claim cl ON cl.claim_id = a.claim_id WHERE cl.run_id = ? ORDER BY a.adj_id";
        try (Connection c = DbUtil.getConnection()) {
            try (PreparedStatement ps = c.prepareStatement(adjSql)) {
                ps.setLong(1, runId);
                try (ResultSet rs = ps.executeQuery()) {
                    while (rs.next()) {
                        Adjudication a = new Adjudication();
                        a.adjId = rs.getLong("adj_id");
                        a.claimId = rs.getLong("claim_id");
                        a.decision = rs.getString("decision");
                        a.note = rs.getString("note");
                        a.createdAt = rs.getString("created_at");
                        adjMap.computeIfAbsent(a.claimId, k -> new ArrayList<>()).add(a);
                    }
                }
            }
            try (PreparedStatement ps = c.prepareStatement(sql)) {
                ps.setLong(1, runId);
                try (ResultSet rs = ps.executeQuery()) {
                    List<Claim> out = new ArrayList<>();
                    while (rs.next()) {
                        Claim cl = map(rs);
                        cl.adjudications = adjMap.getOrDefault(cl.claimId, new ArrayList<>());
                        out.add(cl);
                    }
                    return out;
                }
            }
        }
    }

    public Adjudication addAdjudication(long claimId, String decision, String note) throws SQLException {
        String sql = "INSERT INTO adjudication(claim_id, decision, note) VALUES(?,?,?)";
        try (Connection c = DbUtil.getConnection();
             PreparedStatement ps = c.prepareStatement(sql, Statement.RETURN_GENERATED_KEYS)) {
            ps.setLong(1, claimId);
            ps.setString(2, decision);
            ps.setString(3, note);
            ps.executeUpdate();
            Adjudication a = new Adjudication();
            a.claimId = claimId;
            a.decision = decision;
            a.note = note;
            try (ResultSet k = ps.getGeneratedKeys()) {
                k.next();
                a.adjId = k.getLong(1);
            }
            return a;
        }
    }

    /** 删除一条人工裁决（退错/改主意）；只能删属于该声明的裁决，返回是否真的删掉了 */
    public boolean deleteAdjudication(long claimId, long adjId) throws SQLException {
        String sql = "DELETE FROM adjudication WHERE adj_id = ? AND claim_id = ?";
        try (Connection c = DbUtil.getConnection();
             PreparedStatement ps = c.prepareStatement(sql)) {
            ps.setLong(1, adjId);
            ps.setLong(2, claimId);
            return ps.executeUpdate() > 0;
        }
    }

    public Map<String, Integer> verdictStats() throws SQLException {
        Map<String, Integer> out = new HashMap<>();
        out.put("confirmed", 0);
        out.put("refuted", 0);
        out.put("unsure", 0);
        String sql = "SELECT verdict, COUNT(*) AS n FROM claim GROUP BY verdict";
        try (Connection c = DbUtil.getConnection();
             PreparedStatement ps = c.prepareStatement(sql);
             ResultSet rs = ps.executeQuery()) {
            while (rs.next()) out.put(rs.getString("verdict").toLowerCase(), rs.getInt("n"));
        }
        return out;
    }
}

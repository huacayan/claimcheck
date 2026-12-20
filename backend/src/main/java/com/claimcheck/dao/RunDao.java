package com.claimcheck.dao;

import com.claimcheck.common.DbUtil;
import com.claimcheck.model.CheckRun;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.List;

public class RunDao {

    private static CheckRun map(ResultSet rs) throws SQLException {
        CheckRun r = new CheckRun();
        r.runId = rs.getLong("run_id");
        r.projectId = rs.getLong("project_id");
        r.docPath = rs.getString("doc_path");
        r.docSha256 = rs.getString("doc_sha256");
        r.docChars = rs.getInt("doc_chars");
        r.total = rs.getInt("total");
        r.confirmed = rs.getInt("confirmed");
        r.refuted = rs.getInt("refuted");
        r.unsure = rs.getInt("unsure");
        r.durationMs = rs.getInt("duration_ms");
        r.createdAt = rs.getString("created_at");
        try { r.projectName = rs.getString("project_name"); } catch (SQLException ignored) { }
        long b = rs.getLong("baseline_run_id");
        r.baselineRunId = rs.wasNull() ? null : b;
        r.isBaseline = r.baselineRunId != null && r.baselineRunId.equals(r.runId);
        return r;
    }

    public long insert(CheckRun r) throws SQLException {
        String sql = "INSERT INTO check_run(project_id, doc_path, doc_sha256, doc_chars) VALUES(?,?,?,?)";
        try (Connection c = DbUtil.getConnection();
             PreparedStatement ps = c.prepareStatement(sql, Statement.RETURN_GENERATED_KEYS)) {
            ps.setLong(1, r.projectId);
            ps.setString(2, r.docPath);
            ps.setString(3, r.docSha256);
            ps.setInt(4, r.docChars == null ? 0 : r.docChars);
            ps.executeUpdate();
            try (ResultSet k = ps.getGeneratedKeys()) {
                k.next();
                return k.getLong(1);
            }
        }
    }

    public void finish(long runId, int total, int confirmed, int refuted, int unsure, int durationMs) throws SQLException {
        String sql = "UPDATE check_run SET total=?, confirmed=?, refuted=?, unsure=?, duration_ms=? WHERE run_id=?";
        try (Connection c = DbUtil.getConnection();
             PreparedStatement ps = c.prepareStatement(sql)) {
            ps.setInt(1, total);
            ps.setInt(2, confirmed);
            ps.setInt(3, refuted);
            ps.setInt(4, unsure);
            ps.setInt(5, durationMs);
            ps.setLong(6, runId);
            ps.executeUpdate();
        }
    }

    private static final String SELECT = "SELECT r.*, p.name AS project_name, p.baseline_run_id AS baseline_run_id "
            + "FROM check_run r JOIN project p ON p.project_id = r.project_id ";

    public CheckRun find(long runId) throws SQLException {
        String sql = SELECT + "WHERE r.run_id = ?";
        try (Connection c = DbUtil.getConnection();
             PreparedStatement ps = c.prepareStatement(sql)) {
            ps.setLong(1, runId);
            try (ResultSet rs = ps.executeQuery()) {
                return rs.next() ? map(rs) : null;
            }
        }
    }

    public List<CheckRun> listByProject(long projectId, int limit) throws SQLException {
        String sql = SELECT + "WHERE r.project_id = ? ORDER BY r.run_id DESC LIMIT ?";
        try (Connection c = DbUtil.getConnection();
             PreparedStatement ps = c.prepareStatement(sql)) {
            ps.setLong(1, projectId);
            ps.setInt(2, limit);
            try (ResultSet rs = ps.executeQuery()) {
                List<CheckRun> out = new ArrayList<>();
                while (rs.next()) out.add(map(rs));
                return out;
            }
        }
    }

    public CheckRun latest(long projectId) throws SQLException {
        List<CheckRun> list = listByProject(projectId, 1);
        return list.isEmpty() ? null : list.get(0);
    }

    public void delete(long runId) throws SQLException {
        String sql = "DELETE FROM check_run WHERE run_id = ?";
        try (Connection c = DbUtil.getConnection();
             PreparedStatement ps = c.prepareStatement(sql)) {
            ps.setLong(1, runId);
            ps.executeUpdate();
        }
    }

    public int countRuns() throws SQLException {
        try (Connection c = DbUtil.getConnection();
             PreparedStatement ps = c.prepareStatement("SELECT COUNT(*) FROM check_run");
             ResultSet rs = ps.executeQuery()) {
            rs.next();
            return rs.getInt(1);
        }
    }
}

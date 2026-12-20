package com.claimcheck.dao;

import com.claimcheck.common.DbUtil;
import com.claimcheck.model.Project;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.List;

public class ProjectDao {

    private static Project map(ResultSet rs) throws SQLException {
        Project p = new Project();
        p.projectId = rs.getLong("project_id");
        p.name = rs.getString("name");
        p.repoPath = rs.getString("repo_path");
        p.docPath = rs.getString("doc_path");
        p.dbUrl = rs.getString("db_url");
        p.dbUser = rs.getString("db_user");
        p.dbPassword = rs.getString("db_password");
        long b = rs.getLong("baseline_run_id");
        p.baselineRunId = rs.wasNull() ? null : b;
        p.createdAt = rs.getString("created_at");
        p.updatedAt = rs.getString("updated_at");
        p.hasDb = p.dbUrl != null && !p.dbUrl.isBlank();
        return p;
    }

    public List<Project> list() throws SQLException {
        String sql = "SELECT * FROM project ORDER BY project_id DESC";
        try (Connection c = DbUtil.getConnection();
             PreparedStatement ps = c.prepareStatement(sql);
             ResultSet rs = ps.executeQuery()) {
            List<Project> out = new ArrayList<>();
            while (rs.next()) out.add(map(rs));
            return out;
        }
    }

    public Project find(long id) throws SQLException {
        String sql = "SELECT * FROM project WHERE project_id = ?";
        try (Connection c = DbUtil.getConnection();
             PreparedStatement ps = c.prepareStatement(sql)) {
            ps.setLong(1, id);
            try (ResultSet rs = ps.executeQuery()) {
                return rs.next() ? map(rs) : null;
            }
        }
    }

    public long insert(Project p) throws SQLException {
        String sql = "INSERT INTO project(name, repo_path, doc_path, db_url, db_user, db_password) VALUES(?,?,?,?,?,?)";
        try (Connection c = DbUtil.getConnection();
             PreparedStatement ps = c.prepareStatement(sql, Statement.RETURN_GENERATED_KEYS)) {
            ps.setString(1, p.name);
            ps.setString(2, p.repoPath);
            ps.setString(3, p.docPath);
            ps.setString(4, blankToNull(p.dbUrl));
            ps.setString(5, blankToNull(p.dbUser));
            ps.setString(6, blankToNull(p.dbPassword));
            ps.executeUpdate();
            try (ResultSet k = ps.getGeneratedKeys()) {
                k.next();
                return k.getLong(1);
            }
        }
    }

    public void update(Project p) throws SQLException {
        String sql = "UPDATE project SET name=?, repo_path=?, doc_path=?, db_url=?, db_user=?, db_password=? WHERE project_id=?";
        try (Connection c = DbUtil.getConnection();
             PreparedStatement ps = c.prepareStatement(sql)) {
            ps.setString(1, p.name);
            ps.setString(2, p.repoPath);
            ps.setString(3, p.docPath);
            ps.setString(4, blankToNull(p.dbUrl));
            ps.setString(5, blankToNull(p.dbUser));
            ps.setString(6, blankToNull(p.dbPassword));
            ps.setLong(7, p.projectId);
            ps.executeUpdate();
        }
    }

    public void setBaseline(long projectId, Long runId) throws SQLException {
        String sql = "UPDATE project SET baseline_run_id=? WHERE project_id=?";
        try (Connection c = DbUtil.getConnection();
             PreparedStatement ps = c.prepareStatement(sql)) {
            if (runId == null) ps.setNull(1, java.sql.Types.BIGINT);
            else ps.setLong(1, runId);
            ps.setLong(2, projectId);
            ps.executeUpdate();
        }
    }

    public void delete(long projectId) throws SQLException {
        // 外键 ON DELETE CASCADE 会连带删 runs / claims / adjudications
        String sql = "DELETE FROM project WHERE project_id=?";
        try (Connection c = DbUtil.getConnection();
             PreparedStatement ps = c.prepareStatement(sql)) {
            ps.setLong(1, projectId);
            ps.executeUpdate();
        }
    }

    private static String blankToNull(String s) {
        return (s == null || s.trim().isEmpty()) ? null : s.trim();
    }
}

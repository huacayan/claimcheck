package com.claimcheck.servlet;

import com.claimcheck.common.DbUtil;
import com.claimcheck.common.WebUtil;
import jakarta.servlet.annotation.WebServlet;
import jakarta.servlet.http.HttpServlet;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;

import java.io.IOException;
import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.Statement;
import java.util.LinkedHashMap;
import java.util.Map;

@WebServlet("/api/stats/overview")
public class StatsServlet extends HttpServlet {
    @Override
    protected void doGet(HttpServletRequest req, HttpServletResponse resp) throws IOException {
        try {
            String sql = "SELECT "
                    + "(SELECT COUNT(*) FROM project) AS projects, "
                    + "(SELECT COUNT(*) FROM check_run) AS runs, "
                    + "(SELECT COUNT(*) FROM claim) AS claims, "
                    + "(SELECT COUNT(*) FROM claim WHERE verdict='CONFIRMED') AS confirmed, "
                    + "(SELECT COUNT(*) FROM claim WHERE verdict='REFUTED') AS refuted, "
                    + "(SELECT COUNT(*) FROM claim WHERE verdict='UNSURE') AS unsure, "
                    + "(SELECT COUNT(*) FROM adjudication) AS adjudications";
            Map<String, Object> out = new LinkedHashMap<>();
            try (Connection c = DbUtil.getConnection();
                 Statement st = c.createStatement();
                 ResultSet rs = st.executeQuery(sql)) {
                rs.next();
                out.put("projects", rs.getInt("projects"));
                out.put("runs", rs.getInt("runs"));
                out.put("claims", rs.getInt("claims"));
                out.put("confirmed", rs.getInt("confirmed"));
                out.put("refuted", rs.getInt("refuted"));
                out.put("unsure", rs.getInt("unsure"));
                out.put("adjudications", rs.getInt("adjudications"));
            }
            WebUtil.ok(resp, out);
        } catch (Exception e) {
            ProjectServlet.handle(resp, e);
        }
    }
}

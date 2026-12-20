package com.claimcheck.servlet;

import com.claimcheck.common.BizException;
import com.claimcheck.common.WebUtil;
import jakarta.servlet.annotation.WebServlet;
import jakarta.servlet.http.HttpServlet;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;

import java.io.IOException;
import java.util.LinkedHashMap;
import java.util.Map;

@WebServlet("/api/ping")
public class PingServlet extends HttpServlet {
    @Override
    protected void doGet(HttpServletRequest req, HttpServletResponse resp) throws IOException {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("pong", true);
        m.put("time", java.time.LocalDateTime.now().toString());
        WebUtil.ok(resp, m);
    }
}

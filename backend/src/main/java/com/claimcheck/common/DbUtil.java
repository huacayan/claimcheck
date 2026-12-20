package com.claimcheck.common;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.util.Properties;

/**
 * 数据库连接：读 classpath 的 db.properties，环境变量优先。
 *   CLAIMCHECK_DB_URL / CLAIMCHECK_DB_USER / CLAIMCHECK_DB_PASSWORD
 * 课程设计用无池的 DriverManager，够用；生产环境换连接池。
 */
public final class DbUtil {
    private static final String URL;
    private static final String USER;
    private static final String PASSWORD;

    static {
        Properties p = new Properties();
        try (InputStream in = DbUtil.class.getClassLoader().getResourceAsStream("db.properties")) {
            if (in != null) p.load(new InputStreamReader(in, StandardCharsets.UTF_8));
        } catch (Exception ignored) { }
        URL = env("CLAIMCHECK_DB_URL", p.getProperty("db.url", "jdbc:mysql://localhost:3306/claimcheck?useUnicode=true&characterEncoding=utf8&serverTimezone=Asia/Shanghai&allowPublicKeyRetrieval=true&useSSL=false"));
        USER = env("CLAIMCHECK_DB_USER", p.getProperty("db.username", "root"));
        PASSWORD = env("CLAIMCHECK_DB_PASSWORD", p.getProperty("db.password", ""));
        try {
            Class.forName("com.mysql.cj.jdbc.Driver");
        } catch (ClassNotFoundException e) {
            throw new ExceptionInInitializerError("MySQL 驱动缺失：" + e.getMessage());
        }
    }

    private DbUtil() {}

    public static Connection getConnection() throws SQLException {
        return DriverManager.getConnection(URL, USER, PASSWORD);
    }

    private static String env(String key, String fallback) {
        String v = System.getenv(key);
        return (v != null && !v.trim().isEmpty()) ? v.trim() : fallback;
    }
}

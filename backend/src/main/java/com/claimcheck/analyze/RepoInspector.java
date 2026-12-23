package com.claimcheck.analyze;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * 识别一个本地仓库能自动推断出来的信息：项目名、要核验的文档、数据库连接、技术栈。
 *
 * <p>全部只读：只看文件名和少量配置文件的键值，不执行被核验项目的代码。</p>
 */
public final class RepoInspector {

    private RepoInspector() {
    }

    /** 文档候选，按优先级排列（README 最优先，因为它是「对外说明」的那份）。 */
    private static final String[] DOC_CANDIDATES = {
            "README.md", "readme.md", "Readme.md", "README.MD",
            "AGENTS.md", "agents.md", "CONTRIBUTING.md"
    };

    /** 常见的数据库配置位置（相对仓库根）。 */
    private static final String[] DB_CONFIG_FILES = {
            "db.properties", "application.properties", "application.yml", "application.yaml",
            "src/main/resources/db.properties",
            "src/main/resources/application.properties",
            "src/main/resources/application.yml",
            "backend/src/main/resources/db.properties",
            "backend/src/main/resources/application.properties",
            "backend/src/main/resources/application.yml",
            "config/application.yml"
    };

    /** 配置文件名的备选形式（.example / .sample / .template 模板也认）。 */
    private static final String[] CONFIG_SUFFIXES = {"", ".example", ".sample", ".template", ".dist"};

    /** 识别结果。 */
    public static Map<String, Object> inspect(String repoPath) {
        Map<String, Object> out = new LinkedHashMap<>();
        if (repoPath == null || repoPath.isBlank()) {
            out.put("ok", false);
            return out;
        }
        Path root = Paths.get(repoPath).toAbsolutePath().normalize();
        out.put("path", root.toString());
        if (!Files.isDirectory(root)) {
            out.put("ok", false);
            out.put("error", "目录不存在");
            return out;
        }
        out.put("ok", true);
        out.put("name", fileNameOf(root));
        out.put("docPath", detectDoc(root));
        out.put("docCandidates", listDocs(root));

        Map<String, Object> db = detectDb(root);
        out.putAll(db);

        out.put("tech", detectTech(root));
        out.put("sqlFiles", listSql(root));
        return out;
    }

    /** 文件夹名作为项目名；取不到就用父目录名。 */
    private static String fileNameOf(Path root) {
        Path name = root.getFileName();
        if (name == null) {
            Path parent = root.getParent();
            name = parent == null ? root : parent;
        }
        String s = name.toString();
        return s.isEmpty() ? root.toString() : s;
    }

    /** 挑一份最合适的文档用于对账；仓库里没有 markdown 时返回空串。 */
    public static String detectDoc(Path root) {
        for (String c : DOC_CANDIDATES) {
            Path p = root.resolve(c);
            if (Files.isRegularFile(p)) {
                return c;
            }
        }
        // 根目录没有就看一层子目录（docs/、paper/ 等），带路径返回
        for (String sub : new String[]{"docs", "doc", "paper"}) {
            Path dir = root.resolve(sub);
            if (!Files.isDirectory(dir)) {
                continue;
            }
            for (String c : DOC_CANDIDATES) {
                Path p = dir.resolve(c);
                if (Files.isRegularFile(p)) {
                    return sub + "/" + c;
                }
            }
        }
        List<String> docs = listDocs(root);
        return docs.isEmpty() ? "" : docs.get(0);
    }

    /** 根目录下的 markdown 文档（排除隐藏目录里的）。 */
    private static List<String> listDocs(Path root) {
        List<String> out = new ArrayList<>();
        try (java.util.stream.Stream<Path> s = Files.list(root)) {
            s.filter(Files::isRegularFile)
                    .filter(p -> p.getFileName().toString().toLowerCase(Locale.ROOT).endsWith(".md"))
                    .filter(p -> !p.getFileName().toString().startsWith("."))
                    .forEach(p -> out.add(p.getFileName().toString()));
        } catch (IOException ignore) {
        }
        out.sort(String::compareToIgnoreCase);
        return out;
    }

    /** 识别数据库连接：优先读配置文件，其次看 .sql 里的库名。 */
    private static Map<String, Object> detectDb(Path root) {
        Map<String, Object> out = new LinkedHashMap<>();
        for (String rel : DB_CONFIG_FILES) {
            for (String suffix : CONFIG_SUFFIXES) {
                Path p = root.resolve(rel + suffix);
                if (!Files.isRegularFile(p)) {
                    continue;
                }
                String text;
                try {
                    text = Files.readString(p, StandardCharsets.UTF_8);
                } catch (Exception e) {
                    continue;
                }
                Map<String, Object> found = parseDbConfig(text);
                if (found != null) {
                    out.putAll(found);
                    out.put("dbSource", rel + suffix);
                    return out;
                }
            }
        }
        // 没有配置文件，就看 .sql 脚本里建了什么库
        for (String sql : listSql(root)) {
            String text;
            try {
                text = Files.readString(root.resolve(sql), StandardCharsets.UTF_8);
            } catch (Exception e) {
                continue;
            }
            for (String raw : text.split("\\r?\\n")) {
                String line = raw.trim();
                String upper = line.toUpperCase(Locale.ROOT);
                if (upper.startsWith("CREATE DATABASE")) {
                    String dbName = line.replaceAll("(?i)^CREATE\\s+DATABASE\\s+(?:IF\\s+NOT\\s+EXISTS\\s+)?", "")
                            .replaceAll("[`\"';].*$", "").trim();
                    if (!dbName.isEmpty()) {
                        out.put("dbUrl", "jdbc:mysql://localhost:3306/" + dbName);
                        out.put("dbUser", "");
                        out.put("dbPassword", "");
                        out.put("dbSource", sql);
                        return out;
                    }
                }
            }
        }
        return out;
    }

    /** 从配置文本里读出 jdbc url / 用户名 / 密码；没有 url 就返回 null。 */
    private static Map<String, Object> parseDbConfig(String text) {
        String url = null;
        String user = null;
        String password = null;
        for (String raw : text.split("\\r?\\n")) {
            String line = raw.trim();
            if (line.isEmpty() || line.startsWith("#") || line.startsWith("!")) {
                continue;
            }
            int i = line.indexOf('=');
            if (i <= 0) {
                i = line.indexOf(':');
                if (i <= 0) {
                    continue;
                }
            }
            String key = line.substring(0, i).trim().toLowerCase(Locale.ROOT);
            String val = line.substring(i + 1).trim();
            if (val.startsWith("{") && val.endsWith("}")) {
                val = val.substring(1, val.length() - 1).trim();
            }
            if (val.isEmpty()) {
                continue;
            }
            if (url == null && key.endsWith("url") && val.startsWith("jdbc:")) {
                url = val;
            } else if (user == null && (key.equals("username") || key.equals("user")
                    || key.endsWith(".username") || key.endsWith(".user"))) {
                user = val;
            } else if (password == null && (key.equals("password") || key.equals("pass")
                    || key.endsWith(".password") || key.endsWith(".pass"))) {
                password = val;
            }
        }
        if (url == null) {
            return null;
        }
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("dbUrl", url);
        out.put("dbUser", user == null ? "" : user);
        out.put("dbPassword", password == null ? "" : password);
        return out;
    }

    /** 仓库里的 .sql 文件（相对路径）。 */
    private static List<String> listSql(Path root) {
        List<String> out = new ArrayList<>();
        try (java.util.stream.Stream<Path> s = Files.list(root)) {
            s.filter(Files::isRegularFile)
                    .filter(p -> p.getFileName().toString().toLowerCase(Locale.ROOT).endsWith(".sql"))
                    .forEach(p -> out.add(p.getFileName().toString()));
        } catch (IOException ignore) {
        }
        out.sort(String::compareToIgnoreCase);
        return out;
    }

    /** 粗粒度技术栈识别，供界面提示用。 */
    private static List<String> detectTech(Path root) {
        List<String> out = new ArrayList<>();
        if (Files.isRegularFile(root.resolve("pom.xml"))) {
            out.add("Maven/Java");
        }
        if (Files.isRegularFile(root.resolve("package.json"))) {
            out.add("Node/Web");
        }
        if (Files.isRegularFile(root.resolve("requirements.txt"))
                || Files.isRegularFile(root.resolve("pyproject.toml"))) {
            out.add("Python");
        }
        if (Files.isRegularFile(root.resolve("docker-compose.yml"))
                || Files.isRegularFile(root.resolve("Dockerfile"))) {
            out.add("Docker");
        }
        if (Files.isDirectory(root.resolve(".git"))) {
            out.add("Git 仓库");
        }
        return out;
    }
}

package com.claimcheck.servlet;

import com.claimcheck.common.BizException;
import com.claimcheck.common.WebUtil;
import jakarta.servlet.annotation.WebServlet;
import jakarta.servlet.http.HttpServlet;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;

import java.io.IOException;
import java.nio.file.DirectoryStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 本机目录浏览（给「新建项目」的文件夹选择器用）。
 * GET /api/fs/dirs             -> 列出磁盘根（C:\、D:\ ...）
 * GET /api/fs/dirs?path=C:\xx  -> 列出该目录下的子文件夹 + 上级路径
 * 只读，不返回文件内容；隐藏/系统目录不列出。
 */
@WebServlet("/api/fs/*")
public class FsServlet extends HttpServlet {

    @Override
    protected void doGet(HttpServletRequest req, HttpServletResponse resp) throws IOException {
        try {
            String[] seg = WebUtil.segments(req);
            if (seg.length == 0 || !"dirs".equals(seg[0])) throw new BizException(404, "接口不存在");

            String path = req.getParameter("path");
            Map<String, Object> out = new LinkedHashMap<>();
            List<Map<String, String>> dirs = new ArrayList<>();

            if (path == null || path.isBlank()) {
                out.put("path", "");
                out.put("parent", null);
                for (java.io.File root : java.io.File.listRoots()) {
                    Map<String, String> m = new LinkedHashMap<>();
                    String rp = root.getAbsolutePath();
                    m.put("name", rp);
                    m.put("path", rp);
                    m.put("kind", "drive");
                    dirs.add(m);
                }
                out.put("dirs", dirs);
                WebUtil.ok(resp, out);
                return;
            }

            Path dir = Paths.get(path);
            if (!Files.isDirectory(dir)) throw new BizException(400, "目录不存在：" + path);
            dir = dir.toAbsolutePath().normalize();
            out.put("path", dir.toString());
            Path parent = dir.getParent();
            out.put("parent", parent == null ? null : parent.toString());

            try (DirectoryStream<Path> ds = Files.newDirectoryStream(dir)) {
                for (Path p : ds) {
                    try {
                        if (!Files.isDirectory(p)) continue;
                        String name = p.getFileName() == null ? "" : p.getFileName().toString();
                        if (name.isEmpty() || name.startsWith(".") || name.startsWith("$")) continue;
                        if (name.equalsIgnoreCase("System Volume Information")) continue;
                        if (Files.isHidden(p)) continue;
                        Map<String, String> m = new LinkedHashMap<>();
                        m.put("name", name);
                        m.put("path", p.toAbsolutePath().toString());
                        m.put("kind", "dir");
                        dirs.add(m);
                    } catch (Exception ignored) { }
                }
            }
            dirs.sort(Comparator.comparing(a -> a.get("name").toLowerCase()));
            out.put("dirs", dirs);
            WebUtil.ok(resp, out);
        } catch (Exception e) {
            ProjectServlet.handle(resp, e);
        }
    }
}

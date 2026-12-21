package com.claimcheck.servlet;

import com.claimcheck.analyze.RepoInspector;
import com.claimcheck.common.BizException;
import com.claimcheck.common.FolderPicker;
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
 * 本机目录浏览 / 系统文件夹选择器（给「新建项目」的仓库路径用）。
 * GET  /api/fs/dirs             -> 列出磁盘根（C:\、D:\ ...）
 * GET  /api/fs/dirs?path=C:\xx  -> 列出该目录下的子文件夹 + 上级路径
 * POST /api/fs/pick             -> 在服务端（= 用户本机）弹出 Windows 系统文件夹选择框，
 *                                  返回所选路径，并附上自动识别出的仓库信息
 * GET  /api/fs/inspect?path=... -> 只做识别，不弹框（给网页目录浏览那条兜底路径用）
 * 只读，不返回文件内容；隐藏/系统目录不列出。
 */
@WebServlet("/api/fs/*")
public class FsServlet extends HttpServlet {

    @Override
    protected void doPost(HttpServletRequest req, HttpServletResponse resp) throws IOException {
        try {
            String[] seg = WebUtil.segments(req);
            if (seg.length != 1 || !"pick".equals(seg[0])) throw new BizException(404, "接口不存在");
            Map<String, Object> b = WebUtil.bodyMap(req);
            String initial = WebUtil.str(b, "initialPath");
            String picked = pickFolder(initial);
            Map<String, Object> out = new LinkedHashMap<>();
            out.put("path", picked); // null = 用户取消
            if (picked != null) {
                out.put("repo", RepoInspector.inspect(picked));
            }
            java.util.logging.Logger.getLogger("ClaimCheck.Fs")
                    .info("pick -> path=" + picked + " repo=" + out.get("repo"));
            WebUtil.ok(resp, out);
        } catch (Exception e) {
            ProjectServlet.handle(resp, e);
        }
    }

    /** 弹出 Windows 新版文件夹选择框（Explorer 样式：面包屑、搜索、左侧导航）。 */
    private static String pickFolder(String initial) throws Exception {
        if (!FolderPicker.isWindows()) {
            throw new BizException(400, "只有 Windows 后端能弹系统文件夹对话框，请用网页目录浏览");
        }
        return FolderPicker.pick(initial);
    }

    @Override
    protected void doGet(HttpServletRequest req, HttpServletResponse resp) throws IOException {
        try {
            String[] seg = WebUtil.segments(req);
            if (seg.length == 1 && "inspect".equals(seg[0])) {
                WebUtil.ok(resp, RepoInspector.inspect(req.getParameter("path")));
                return;
            }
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

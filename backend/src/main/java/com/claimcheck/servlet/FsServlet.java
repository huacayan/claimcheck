package com.claimcheck.servlet;

import com.claimcheck.common.BizException;
import com.claimcheck.common.WebUtil;
import jakarta.servlet.annotation.WebServlet;
import jakarta.servlet.http.HttpServlet;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.DirectoryStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.Base64;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 本机目录浏览 / 系统文件夹选择器（给「新建项目」的仓库路径用）。
 * GET  /api/fs/dirs             -> 列出磁盘根（C:\、D:\ ...）
 * GET  /api/fs/dirs?path=C:\xx  -> 列出该目录下的子文件夹 + 上级路径
 * POST /api/fs/pick             -> 在服务端（= 用户本机）弹出 Windows 系统文件夹选择框，返回所选路径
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
            WebUtil.ok(resp, out);
        } catch (Exception e) {
            ProjectServlet.handle(resp, e);
        }
    }

    /** 调用 Windows 的 Shell 文件夹选择对话框（Shell.Application.BrowseForFolder，新版样式）。 */
    private static String pickFolder(String initial) throws Exception {
        String os = System.getProperty("os.name", "").toLowerCase();
        if (!os.contains("win")) {
            throw new BizException(400, "只有 Windows 后端能弹系统文件夹对话框，请用网页目录浏览");
        }
        // PowerShell 小脚本（-EncodedCommand 传递，避开引号与执行策略）：
        // 打开可输入路径、可新建文件夹的 Shell 文件夹选择框，取消则不输出。
        String ps = String.join("\n",
                "$ErrorActionPreference = 'Stop'",
                "$shell = New-Object -ComObject Shell.Application",
                "$flags = 0x40 -bor 0x10",
                "$p = $env:CC_INITIAL",
                "if ([string]::IsNullOrWhiteSpace($p)) { $p = 0 }",
                "$folder = $shell.BrowseForFolder(0, '选择项目文件夹', $flags, $p)",
                "if ($folder -ne $null) { [Console]::Out.Write($folder.Self.Path) }"
        );
        String enc = Base64.getEncoder().encodeToString(ps.getBytes(StandardCharsets.UTF_16LE));
        ProcessBuilder pb = new ProcessBuilder("powershell.exe", "-NoProfile", "-STA", "-EncodedCommand", enc);
        if (initial != null && !initial.isBlank()) pb.environment().put("CC_INITIAL", initial);
        Process p = pb.start();
        String out = new String(p.getInputStream().readAllBytes(), StandardCharsets.UTF_8).trim();
        String err = new String(p.getErrorStream().readAllBytes(), StandardCharsets.UTF_8).trim();
        int code = p.waitFor();
        if (code != 0) {
            throw new BizException(500, "无法弹出系统文件夹对话框"
                    + (err.isEmpty() ? "" : "：" + err.substring(0, Math.min(200, err.length()))));
        }
        return out.isEmpty() ? null : out;
    }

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

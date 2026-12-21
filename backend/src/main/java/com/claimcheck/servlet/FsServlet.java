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

    /** Windows 10/11 新版资源管理器样式文件夹选择框（IFileOpenDialog + FOS_PICKFOLDERS）的内联 C#。 */
    private static final String PICKER_CS = """
            using System;
            using System.Runtime.InteropServices;

            [ComImport, Guid("DC1C5A9C-E88A-4dde-A5A1-60F82A20AEF7")]
            public class CcFileOpenDialog { }

            [ComImport, Guid("42f85136-db7e-439c-85f1-e4075d135fc8"), InterfaceType(ComInterfaceType.InterfaceIsIUnknown)]
            public interface CcIFileDialog
            {
                [PreserveSig] int Show(IntPtr parent);
                void SetFileTypes(uint cFileTypes, IntPtr rgFilterSpec);
                void SetFileTypeIndex(uint iFileType);
                void GetFileTypeIndex(out uint piFileType);
                void Advise(IntPtr pfde, out uint pdwCookie);
                void Unadvise(uint dwCookie);
                void SetOptions(uint fos);
                void GetOptions(out uint pfos);
                void SetDefaultFolder(CcIShellItem psi);
                void SetFolder(CcIShellItem psi);
                void GetFolder(out CcIShellItem ppsi);
                void GetCurrentSelection(out CcIShellItem ppsi);
                void SetFileName([MarshalAs(UnmanagedType.LPWStr)] string pszName);
                void GetFileName([MarshalAs(UnmanagedType.LPWStr)] out string pszName);
                void SetTitle([MarshalAs(UnmanagedType.LPWStr)] string pszTitle);
                void SetOkButtonLabel([MarshalAs(UnmanagedType.LPWStr)] string pszText);
                void SetFileNameLabel([MarshalAs(UnmanagedType.LPWStr)] string pszLabel);
                void GetResult(out CcIShellItem ppsi);
            }

            [ComImport, Guid("43826D1E-E718-42EE-BC55-A1E261C37BFE"), InterfaceType(ComInterfaceType.InterfaceIsIUnknown)]
            public interface CcIShellItem
            {
                void BindToHandler(IntPtr pbc, ref Guid bhid, ref Guid riid, out IntPtr ppv);
                void GetParent(out CcIShellItem ppsi);
                void GetDisplayName(uint sigdnName, [MarshalAs(UnmanagedType.LPWStr)] out string ppszName);
                void GetAttributes(uint sfgaoMask, out uint psfgaoAttribs);
                void Compare(CcIShellItem psi, uint hint, out int piOrder);
            }

            public static class CcFolderPicker
            {
                [DllImport("shell32.dll", CharSet = CharSet.Unicode, PreserveSig = false)]
                private static extern void SHCreateItemFromParsingName(string pszPath, IntPtr pbc, ref Guid riid, [MarshalAs(UnmanagedType.Interface)] out CcIShellItem ppv);

                public static string Pick(string title, string initial)
                {
                    var dlg = (CcIFileDialog)new CcFileOpenDialog();
                    uint opts;
                    dlg.GetOptions(out opts);
                    opts |= 0x20u | 0x40u | 0x800u | 0x8u;
                    dlg.SetOptions(opts);
                    if (title != null && title.Length > 0) dlg.SetTitle(title);
                    if (initial != null && initial.Length > 0)
                    {
                        try
                        {
                            Guid iid = new Guid("43826D1E-E718-42EE-BC55-A1E261C37BFE");
                            CcIShellItem item;
                            SHCreateItemFromParsingName(initial, IntPtr.Zero, ref iid, out item);
                            if (item != null) dlg.SetFolder(item);
                        }
                        catch { }
                    }
                    if (dlg.Show(IntPtr.Zero) != 0) return null;
                    CcIShellItem res;
                    dlg.GetResult(out res);
                    string path;
                    res.GetDisplayName(0x80058000u, out path);
                    return path;
                }
            }
            """;

    /** 弹出 Windows 新版文件夹选择框（Explorer 样式：面包屑、搜索、左侧导航）。 */
    private static String pickFolder(String initial) throws Exception {
        String os = System.getProperty("os.name", "").toLowerCase();
        if (!os.contains("win")) {
            throw new BizException(400, "只有 Windows 后端能弹系统文件夹对话框，请用网页目录浏览");
        }
        // PowerShell 小脚本（-EncodedCommand 传递）：内联 C# 调 IFileOpenDialog(FOS_PICKFOLDERS)，
        // 弹出的是资源管理器样式的新版文件夹选择框；取消则不输出。
        String ps = String.join("\n",
                "$ErrorActionPreference = 'Stop'",
                "$src = @'",
                PICKER_CS,
                "'@",
                "Add-Type -TypeDefinition $src -Language CSharp",
                "$p = [CcFolderPicker]::Pick('选择项目文件夹', $env:CC_INITIAL)",
                "if ($p) { [Console]::Out.Write($p) }"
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

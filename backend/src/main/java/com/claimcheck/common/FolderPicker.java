package com.claimcheck.common;

import com.sun.jna.Function;
import com.sun.jna.Memory;
import com.sun.jna.Native;
import com.sun.jna.Pointer;
import com.sun.jna.Structure;
import com.sun.jna.WString;
import com.sun.jna.ptr.PointerByReference;
import com.sun.jna.ptr.IntByReference;
import com.sun.jna.win32.StdCallLibrary;

import java.util.ArrayList;
import java.util.List;

/**
 * Windows 自带的「资源管理器样式」文件夹选择框（IFileOpenDialog + FOS_PICKFOLDERS）。
 *
 * <p>直接在 JVM 进程内调用 Windows Shell 的 COM 接口，不启动子进程、不依赖 PowerShell，
 * 因此在 Tomcat 里也能弹出来。必须在 STA 线程上调用，{@link #pick(String)} 已代为处理。</p>
 */
public final class FolderPicker {

    private FolderPicker() {
    }

    /** IFileDialog 的 vtable 槽位（0 起，含 IUnknown 的 3 个）。 */
    private static final int SLOT_SHOW = 3;
    private static final int SLOT_SET_OPTIONS = 9;
    private static final int SLOT_GET_OPTIONS = 10;
    private static final int SLOT_SET_FOLDER = 12;
    private static final int SLOT_SET_TITLE = 17;
    private static final int SLOT_SET_OK_LABEL = 18;
    private static final int SLOT_GET_RESULT = 20;

    /**
     * IShellItem 的 vtable 槽位。
     * IShellItem 继承 IUnknown（QueryInterface / AddRef / Release 占槽 0-2），
     * 然后才是 BindToHandler(3) / GetParent(4) / GetDisplayName(5) / GetAttributes(6) / Compare(7)。
     */
    private static final int ITEM_GET_DISPLAY_NAME = 5;

    private static final int CLSCTX_INPROC_SERVER = 1;
    private static final int COINIT_APARTMENTTHREADED = 0x2;
    private static final int FOS_PICKFOLDERS = 0x20;
    private static final int FOS_FORCEFILESYSTEM = 0x40;
    private static final int FOS_NOCHANGEDIR = 0x8;
    private static final int FOS_PATHMUSTEXIST = 0x800;
    private static final int SIGDN_FILESYSPATH = 0x80058000;

    private static final int GWL_EXSTYLE = -20;
    private static final int WS_EX_TOOLWINDOW = 0x80;
    private static final int SWP_NOSIZE = 0x0001;
    private static final int SWP_NOMOVE = 0x0002;
    private static final int SWP_FRAMECHANGED = 0x0020;
    private static final int SWP_SHOWWINDOW = 0x0040;
    private static final int SW_SHOW = 5;
    private static final Pointer HWND_TOPMOST = Pointer.createConstant(-1);
    private static final Pointer HWND_NOTOPMOST = Pointer.createConstant(-2);

    /** 对话框打开期间置顶用的标志，Show() 返回后清掉。 */
    private static volatile boolean dialogOpen = false;

    private static final String CLSID_FILE_OPEN_DIALOG = "DC1C5A9C-E88A-4dde-A5A1-60F82A20AEF7";
    private static final String IID_IFILE_DIALOG = "42f85136-db7e-439c-85f1-e4075d135fc8";
    private static final String IID_ISHELL_ITEM = "43826D1E-E718-42EE-BC55-A1E261C37BFE";

    public interface Ole32 extends StdCallLibrary {
        Ole32 INSTANCE = Native.load("ole32", Ole32.class);

        int CoInitializeEx(Pointer pvReserved, int coInit);

        void CoUninitialize();

        int CoCreateInstance(GUID rclsid, Pointer pUnkOuter, int dwClsContext, GUID riid, PointerByReference ppv);
    }

    public interface Shell32 extends StdCallLibrary {
        Shell32 INSTANCE = Native.load("shell32", Shell32.class);

        int SHCreateItemFromParsingName(WString pszPath, Pointer pbc, GUID riid, PointerByReference ppv);
    }

    public interface User32 extends StdCallLibrary {
        User32 INSTANCE = Native.load("user32", User32.class);

        Pointer GetForegroundWindow();

        boolean SetForegroundWindow(Pointer hWnd);

        Pointer FindWindowW(WString lpClassName, WString lpWindowName);

        boolean SetWindowPos(Pointer hWnd, Pointer hWndInsertAfter, int x, int y, int cx, int cy, int uFlags);

        boolean ShowWindow(Pointer hWnd, int nCmdShow);

        int GetWindowLongW(Pointer hWnd, int nIndex);

        int SetWindowLongW(Pointer hWnd, int nIndex, int dwNewLong);

        boolean IsWindowVisible(Pointer hWnd);

        boolean IsWindow(Pointer hWnd);

        int GetWindowTextLengthW(Pointer hWnd);

        int GetWindowTextW(Pointer hWnd, WString lpString, int nMaxCount);

        int GetWindowThreadProcessId(Pointer hWnd, IntByReference lpdwProcessId);
    }

    @Structure.FieldOrder({"data1", "data2", "data3", "data4"})
    public static class GUID extends Structure {
        public int data1;
        public short data2;
        public short data3;
        public byte[] data4 = new byte[8];

        public GUID() {
        }

        public static GUID of(String text) {
            String[] p = text.split("-");
            GUID g = new GUID();
            g.data1 = (int) Long.parseLong(p[0], 16);
            g.data2 = (short) Long.parseLong(p[1], 16);
            g.data3 = (short) Long.parseLong(p[2], 16);
            String tail = p[3] + p[4];          // 最后两段合起来才是 8 字节
            for (int i = 0; i < 8; i++) {
                g.data4[i] = (byte) Integer.parseInt(tail.substring(i * 2, i * 2 + 2), 16);
            }
            return g;
        }
    }

    /** 只支持 Windows；调用方负责处理返回值。 */
    public static boolean isWindows() {
        return System.getProperty("os.name", "").toLowerCase().contains("win");
    }

    /**
     * 弹出系统的文件夹选择框，返回所选文件夹的绝对路径；用户取消或弹不出时返回 null 或抛异常。
     * 会等到用户选完才返回，因此放到独立的 STA 线程里执行。
     */
    public static String pick(String initialPath) throws Exception {
        final String[] result = new String[1];
        final Throwable[] error = new Throwable[1];
        final Pointer owner = captureOwnerWindow();
        Thread t = new Thread(() -> {
            try {
                result[0] = pickOnCurrentThread(initialPath, owner);
            } catch (Throwable e) {
                error[0] = e;
            }
        }, "claimcheck-folder-picker");
        t.setDaemon(true);
        t.start();
        t.join();
        if (error[0] != null) {
            throw new RuntimeException(String.valueOf(error[0].getMessage()), error[0]);
        }
        return result[0];
    }

    /**
     * 弹框前拿到的“当前前台窗口”（通常是浏览器），用来把对话框挂成它的模态子窗，弹在它正上方。
     *
     * <p>只接受可见、有标题、且不属于本 JVM 进程的窗口；拿不到就用 null，
     * 此时对话框作为独立顶层窗口弹出，仍会显示在任务栏最前面。</p>
     */
    private static Pointer captureOwnerWindow() {
        try {
            Pointer fg = User32.INSTANCE.GetForegroundWindow();
            if (fg == null || !User32.INSTANCE.IsWindow(fg) || !User32.INSTANCE.IsWindowVisible(fg)) {
                return null;
            }
            if (User32.INSTANCE.GetWindowTextLengthW(fg) <= 0) {
                return null;
            }
            IntByReference pid = new IntByReference();
            User32.INSTANCE.GetWindowThreadProcessId(fg, pid);
            if (pid.getValue() == currentPid()) {
                return null;      // 不能把自己当父窗口
            }
            return fg;
        } catch (Throwable ignore) {
            return null;
        }
    }

    private static long currentPid() {
        try {
            return ProcessHandle.current().pid();
        } catch (Throwable t) {
            return -1;
        }
    }

    /**
     * Show() 阻塞期间把对话框拉到最前面。
     *
     * <p>两个动作：一是去掉任务栏上的独立图标（加 WS_EX_TOOLWINDOW，让它跟随父窗口而不是
     * 在任务栏单开一个 java 项）；二是在对话框打开期间持续置顶并抢前台，
     * 避免被全屏的浏览器或桌面窗口盖住。</p>
     */
    private static void keepOnTop(final String title) {
        dialogOpen = true;
        Thread t = new Thread(() -> {
            try {
                Pointer hwnd = null;
                while (dialogOpen) {
                    if (hwnd == null) {
                        hwnd = User32.INSTANCE.FindWindowW(null, new WString(title));
                        if (hwnd != null) {
                            // WS_EX_TOOLWINDOW = 0x80：该窗口不在任务栏占位
                            int exStyle = User32.INSTANCE.GetWindowLongW(hwnd, GWL_EXSTYLE);
                            if ((exStyle & WS_EX_TOOLWINDOW) == 0) {
                                User32.INSTANCE.SetWindowLongW(hwnd, GWL_EXSTYLE, exStyle | WS_EX_TOOLWINDOW);
                                User32.INSTANCE.SetWindowPos(hwnd, null, 0, 0, 0, 0,
                                        SWP_NOSIZE | SWP_NOMOVE | SWP_FRAMECHANGED);
                            }
                        }
                    } else {
                        // 先置顶再抢前台：进程不在前台时 SetForegroundWindow 会被系统直接忽略
                        User32.INSTANCE.SetWindowPos(hwnd, HWND_TOPMOST, 0, 0, 0, 0,
                                SWP_NOSIZE | SWP_NOMOVE | SWP_SHOWWINDOW);
                        User32.INSTANCE.SetForegroundWindow(hwnd);
                        User32.INSTANCE.ShowWindow(hwnd, SW_SHOW);
                    }
                    Thread.sleep(300);
                }
                if (hwnd != null) {
                    // 恢复普通层级，免得永远压在其它窗口上面
                    User32.INSTANCE.SetWindowPos(hwnd, HWND_NOTOPMOST, 0, 0, 0, 0,
                            SWP_NOSIZE | SWP_NOMOVE);
                }
            } catch (Throwable ignore) {
            }
        }, "claimcheck-folder-picker-topmost");
        t.setDaemon(true);
        t.start();
    }

    private static String pickOnCurrentThread(String initialPath, Pointer owner) {
        Ole32.INSTANCE.CoInitializeEx(null, COINIT_APARTMENTTHREADED);
        boolean comOk = false;
        try {
            GUID clsid = GUID.of(CLSID_FILE_OPEN_DIALOG);
            GUID iid = GUID.of(IID_IFILE_DIALOG);
            PointerByReference pp = new PointerByReference();
            if (Ole32.INSTANCE.CoCreateInstance(clsid, null, CLSCTX_INPROC_SERVER, iid, pp) != 0
                    || pp.getValue() == null) {
                throw new IllegalStateException("创建系统文件夹对话框失败");
            }
            comOk = true;
            Pointer dlg = pp.getValue();

            int options = getInt(dlg, SLOT_GET_OPTIONS);
            setInt(dlg, SLOT_SET_OPTIONS, options | FOS_PICKFOLDERS | FOS_FORCEFILESYSTEM
                    | FOS_PATHMUSTEXIST | FOS_NOCHANGEDIR);
            call(dlg, SLOT_SET_TITLE, new WString("选择项目文件夹"));
            call(dlg, SLOT_SET_OK_LABEL, new WString("选择文件夹"));

            if (initialPath != null && !initialPath.isBlank()) {
                try {
                    PointerByReference psi = new PointerByReference();
                    if (Shell32.INSTANCE.SHCreateItemFromParsingName(
                            new WString(initialPath), null, GUID.of(IID_ISHELL_ITEM), psi) == 0
                            && psi.getValue() != null) {
                        call(dlg, SLOT_SET_FOLDER, psi.getValue());
                    }
                } catch (Throwable ignore) {
                    // 起始目录不可用时，对话框从默认位置开始
                }
            }

            Function show = fn(dlg, SLOT_SHOW);
            keepOnTop("选择项目文件夹");
            int hr;
            try {
                hr = show.invokeInt(new Object[]{dlg, owner});
            } finally {
                dialogOpen = false;
            }
            java.util.logging.Logger.getLogger("ClaimCheck.Fs")
                    .info("picker Show hr=0x" + Integer.toHexString(hr));
            if (hr != 0) {
                return null;        // 用户取消
            }

            Pointer res = new Memory(8);
            call(dlg, SLOT_GET_RESULT, res);
            Pointer item = res.getPointer(0);
            java.util.logging.Logger.getLogger("ClaimCheck.Fs")
                    .info("picker GetResult item=" + item);
            if (item == null) {
                return null;
            }
            Pointer namePtr = new Memory(8);
            Function getName = fn(item, ITEM_GET_DISPLAY_NAME);
            getName.invokeVoid(new Object[]{item, SIGDN_FILESYSPATH, namePtr});
            Pointer name = namePtr.getPointer(0);
            return name == null ? null : name.getWideString(0);
        } finally {
            if (comOk) {
                try {
                    Ole32.INSTANCE.CoUninitialize();
                } catch (Throwable ignore) {
                }
            }
        }
    }

    private static Function fn(Pointer obj, int slot) {
        Pointer vtable = obj.getPointer(0);
        // 不用 THROW_LAST_ERROR：COM 方法用 HRESULT 返回状态，
        // last-error 是残留值（常为 1008 ERROR_NO_TOKEN），会被误当异常抛出。
        return Function.getFunction(vtable.getPointer((long) slot * 8));
    }

    private static void call(Pointer obj, int slot, Object arg) {
        fn(obj, slot).invokeVoid(new Object[]{obj, arg});
    }

    private static int getInt(Pointer obj, int slot) {
        Memory out = new Memory(4);
        call(obj, slot, out);
        return out.getInt(0);
    }

    private static void setInt(Pointer obj, int slot, int value) {
        fn(obj, slot).invokeVoid(new Object[]{obj, value});
    }
}

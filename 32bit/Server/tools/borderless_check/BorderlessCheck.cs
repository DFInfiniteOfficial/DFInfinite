// Headless check for the borderless patch (Source/tools/patch_sfmiddleware_borderless.py). Not the game: 32-bit, no
// visible window, takes no focus. Build + run (32-bit .NET Framework compiler, ships with Windows):
//   C:\Windows\Microsoft.NET\Framework\v4.0.30319\csc.exe /nologo /platform:x86 /unsafe /out:BorderlessCheck.exe BorderlessCheck.cs
//   BorderlessCheck.exe <patched sfmiddleware.dll copy>
// 1. maps the patched DLL without running it (LoadLibraryEx DONT_RESOLVE_DLL_REFERENCES), points its GetSystemMetrics
//    import slot at the real function and calls the new helper (VA 0158a660 at the preferred base) on fake Windows-module
//    objects: fullscreen / windowed smaller / windowed at the desktop size / one edge at the desktop size / no module;
//    checks the result and that EDX, EBX, ESI, EDI, EBP and ESP come back unchanged.
// --dpi: only prints whether this process is DPI aware (run it with and without __COMPAT_LAYER=HighDpiAware).
// 2. D3D9 on the primary adapter, exactly the engine's windowed path: the desktop size must be an enumerated
//    X8R8G8B8 mode, then CreateDevice(HAL, hidden WS_POPUP window of the desktop size, Windowed=TRUE,
//    BackBuffer = desktop size, D3DFMT_UNKNOWN, DISCARD), GetBackBuffer -> GetDesc must be the desktop size, Clear/Present ok.
using System;
using System.Runtime.InteropServices;

static unsafe class BorderlessCheck
{
    [DllImport("kernel32", SetLastError = true, CharSet = CharSet.Unicode)] static extern IntPtr LoadLibraryExW(string f, IntPtr h, uint fl);
    [DllImport("kernel32")] static extern IntPtr GetModuleHandleW([MarshalAs(UnmanagedType.LPWStr)] string n);
    [DllImport("kernel32")] static extern IntPtr GetProcAddress(IntPtr m, string n);
    [DllImport("kernel32")] static extern bool VirtualProtect(IntPtr a, UIntPtr n, uint p, out uint old);
    [DllImport("kernel32")] static extern IntPtr VirtualAlloc(IntPtr a, UIntPtr n, uint t, uint p);
    [DllImport("user32")] static extern int GetSystemMetrics(int i);
    [DllImport("user32", CharSet = CharSet.Unicode)] static extern IntPtr CreateWindowExW(uint ex, string cls, string name, uint style, int x, int y, int w, int h, IntPtr p, IntPtr m, IntPtr inst, IntPtr lp);
    [DllImport("user32")] static extern bool DestroyWindow(IntPtr h);
    [DllImport("user32")] static extern bool IsWindowVisible(IntPtr h);
    [DllImport("d3d9")] static extern IntPtr Direct3DCreate9(uint v);
    [DllImport("user32")] static extern bool IsProcessDPIAware();

    [UnmanagedFunctionPointer(CallingConvention.StdCall)] delegate int Thunk(IntPtr obj, IntPtr regsOut);
    [UnmanagedFunctionPointer(CallingConvention.StdCall)] delegate uint D_Count(IntPtr self, uint adapter, uint fmt);
    [UnmanagedFunctionPointer(CallingConvention.StdCall)] delegate int D_Enum(IntPtr self, uint adapter, uint fmt, uint i, uint* mode);
    [UnmanagedFunctionPointer(CallingConvention.StdCall)] delegate int D_Create(IntPtr self, uint adapter, uint type, IntPtr focus, uint flags, uint* pp, out IntPtr dev);
    [UnmanagedFunctionPointer(CallingConvention.StdCall)] delegate int D_GetBB(IntPtr self, uint chain, uint i, uint type, out IntPtr surf);
    [UnmanagedFunctionPointer(CallingConvention.StdCall)] delegate int D_GetDesc(IntPtr self, uint* desc);
    [UnmanagedFunctionPointer(CallingConvention.StdCall)] delegate int D_Clear(IntPtr self, uint n, IntPtr rects, uint flags, uint color, float z, uint stencil);
    [UnmanagedFunctionPointer(CallingConvention.StdCall)] delegate int D_Present(IntPtr self, IntPtr a, IntPtr b, IntPtr c, IntPtr d);
    [UnmanagedFunctionPointer(CallingConvention.StdCall)] delegate int D_Scene(IntPtr self);
    [UnmanagedFunctionPointer(CallingConvention.StdCall)] delegate uint D_Release(IntPtr self);

    static int fails = 0;
    static void Check(bool ok, string what) { Console.WriteLine((ok ? "PASS " : "FAIL ") + what); if (!ok) fails++; }
    static T V<T>(IntPtr com, int slot) where T : class
    {
        IntPtr vt = Marshal.ReadIntPtr(com);
        return Marshal.GetDelegateForFunctionPointer(Marshal.ReadIntPtr(vt, slot * 4), typeof(T)) as T;
    }

    static int Main(string[] args)
    {
        if (IntPtr.Size != 4) { Console.WriteLine("must run 32-bit (/platform:x86)"); return 2; }
        if (args.Length > 0 && args[0] == "--dpi")      // the launcher's __COMPAT_LAYER=HighDpiAware reaches the child?
        {
            bool aware = IsProcessDPIAware();
            Console.WriteLine("IsProcessDPIAware = " + aware + "  (__COMPAT_LAYER=" + Environment.GetEnvironmentVariable("__COMPAT_LAYER") + ")");
            return aware ? 0 : 1;
        }
        int sw = GetSystemMetrics(0), sh = GetSystemMetrics(1);
        Console.WriteLine("primary screen (SM_CXSCREEN x SM_CYSCREEN): " + sw + " x " + sh);
        if (args.Length > 0) HelperTests(args[0], sw, sh);
        D3DTests(sw, sh);
        Console.WriteLine(fails == 0 ? "ALL PASS" : (fails + " FAILED"));
        return fails == 0 ? 0 : 1;
    }

    static void HelperTests(string dll, int sw, int sh)
    {
        IntPtr mod = LoadLibraryExW(dll, IntPtr.Zero, 1 /* DONT_RESOLVE_DLL_REFERENCES */);
        Check(mod != IntPtr.Zero, "map patched DLL (err " + Marshal.GetLastWin32Error() + ")");
        if (mod == IntPtr.Zero) return;
        long delta = mod.ToInt64() - 0x00a30000;
        Console.WriteLine("  mapped at 0x" + mod.ToString("x") + (delta != 0 ? " (relocated - the helper is position independent)" : ""));
        IntPtr iat = new IntPtr(0x0158b378 + delta);
        uint old;
        VirtualProtect(iat, (UIntPtr)4, 0x04, out old);
        Marshal.WriteIntPtr(iat, GetProcAddress(GetModuleHandleW("user32"), "GetSystemMetrics"));
        IntPtr helper = new IntPtr(0x0158a660 + delta);
        bool present = Marshal.ReadByte(helper) == 0x8b && Marshal.ReadByte(helper, 0x4e) == 0xc3;
        Check(present, "helper bytes present (an unpatched DLL stops here)");
        if (!present) return;

        // stdcall int thunk(void* wm, int* regs): set sentinels, EAX = wm, call helper, save regs, restore, return al
        var c = new System.Collections.Generic.List<byte>();
        c.AddRange(new byte[] { 0x55, 0x89, 0xE5, 0x53, 0x56, 0x57 });
        c.AddRange(new byte[] { 0xBA, 0x11, 0x11, 0x11, 0x11, 0xBB, 0x22, 0x22, 0x22, 0x22, 0xBE, 0x33, 0x33, 0x33, 0x33, 0xBF, 0x44, 0x44, 0x44, 0x44 });
        c.AddRange(new byte[] { 0x8B, 0x45, 0x08 });                                  // mov eax,[ebp+8]
        c.Add(0xB9); c.AddRange(BitConverter.GetBytes(helper.ToInt32()));            // mov ecx,helper
        c.AddRange(new byte[] { 0x83, 0xEC, 0x10 });                                  // sub esp,10 (keep scratch safe)
        c.AddRange(new byte[] { 0x89, 0x65, 0xF0 });                                  // mov [ebp-10],esp
        c.AddRange(new byte[] { 0xFF, 0xD1 });                                        // call ecx
        c.AddRange(new byte[] { 0x8B, 0x4D, 0x0C });                                  // mov ecx,[ebp+0c] regs
        c.AddRange(new byte[] { 0x89, 0x11, 0x89, 0x59, 0x04, 0x89, 0x71, 0x08, 0x89, 0x79, 0x0C }); // edx,ebx,esi,edi
        c.AddRange(new byte[] { 0x89, 0x61, 0x10 });                                  // mov [ecx+10],esp
        c.AddRange(new byte[] { 0x8B, 0x55, 0xF0, 0x89, 0x51, 0x14 });                // mov edx,[ebp-10]; mov [ecx+14],edx
        c.AddRange(new byte[] { 0x89, 0x69, 0x18 });                                  // mov [ecx+18],ebp
        c.AddRange(new byte[] { 0x0F, 0xB6, 0xC0 });                                  // movzx eax,al
        c.AddRange(new byte[] { 0x8D, 0x65, 0xF4, 0x5F, 0x5E, 0x5B, 0x5D, 0xC2, 0x08, 0x00 }); // lea esp,[ebp-0c]; pop edi/esi/ebx/ebp; ret 8
        IntPtr mem = VirtualAlloc(IntPtr.Zero, (UIntPtr)4096, 0x3000, 0x40);
        Marshal.Copy(c.ToArray(), 0, mem, c.Count);
        var thunk = (Thunk)Marshal.GetDelegateForFunctionPointer(mem, typeof(Thunk));

        IntPtr module = Marshal.AllocHGlobal(0x208), wm = Marshal.AllocHGlobal(0x8c), regs = Marshal.AllocHGlobal(32);
        Func<bool, int, int, bool, int> run = (windowed, w, h, nullModule) =>
        {
            for (int i = 0; i < 0x208; i++) Marshal.WriteByte(module, i, 0);
            Marshal.WriteByte(module, 0x1ec, (byte)(windowed ? 1 : 0));
            Marshal.WriteInt32(module, 0x1e8, w);
            Marshal.WriteInt32(module, 0x1e4, h);
            Marshal.WriteIntPtr(wm, nullModule ? IntPtr.Zero : module);
            int r = thunk(wm, regs);
            bool kept = Marshal.ReadInt32(regs, 0) == 0x11111111 && Marshal.ReadInt32(regs, 4) == 0x22222222 &&
                        Marshal.ReadInt32(regs, 8) == 0x33333333 && Marshal.ReadInt32(regs, 12) == 0x44444444 &&
                        Marshal.ReadInt32(regs, 16) == Marshal.ReadInt32(regs, 20);
            if (!kept) return -1;
            return r;
        };
        Check(run(false, 2560, 1440, false) == 1, "fullscreen -> frameless (1)");
        Check(run(false, 1024, 768, false) == 1, "fullscreen 1024x768 -> frameless (1)");
        Check(run(true, sw - 640, sh - 240, false) == 0, "windowed smaller than the desktop -> framed (0)");
        Check(run(true, sw, sh, false) == 1, "windowed at the desktop size -> borderless (1)");
        Check(run(true, sw, sh - 240, false) == 1, "windowed, full width -> borderless (1)");
        Check(run(true, sw - 640, sh, false) == 1, "windowed, full height -> borderless (1)");
        Check(run(true, sw + 1, sh + 1, false) == 1, "windowed larger than the desktop -> borderless (1)");
        Check(run(true, 1, 1, true) == 0, "no module -> 0 (as the original)");
        Console.WriteLine("  (each case also checked EDX/EBX/ESI/EDI unchanged and ESP balanced)");
    }

    static void D3DTests(int sw, int sh)
    {
        IntPtr d3d = Direct3DCreate9(32);
        Check(d3d != IntPtr.Zero, "Direct3DCreate9 (32-bit)");
        if (d3d == IntPtr.Zero) return;
        const uint X8R8G8B8 = 22;
        uint n = V<D_Count>(d3d, 6)(d3d, 0, X8R8G8B8);
        bool listed = false;
        uint* mode = stackalloc uint[4];
        for (uint i = 0; i < n; i++)
        {
            V<D_Enum>(d3d, 7)(d3d, 0, X8R8G8B8, i, mode);
            if (mode[0] == sw && mode[1] == sh) listed = true;
        }
        Check(listed, "desktop " + sw + "x" + sh + " is an enumerated adapter mode (" + n + " modes) - FUN_0139d590 accepts it");

        IntPtr hwnd = CreateWindowExW(0, "STATIC", "borderless check", 0x80000000 /* WS_POPUP, not visible */, 0, 0, sw, sh,
                                      IntPtr.Zero, IntPtr.Zero, IntPtr.Zero, IntPtr.Zero);
        Check(hwnd != IntPtr.Zero && !IsWindowVisible(hwnd), "hidden WS_POPUP window " + sw + "x" + sh);
        uint* pp = stackalloc uint[14];
        for (int i = 0; i < 14; i++) pp[i] = 0;
        pp[0] = (uint)sw; pp[1] = (uint)sh; pp[2] = 0; pp[3] = 1; pp[6] = 1 /* DISCARD */; pp[7] = (uint)hwnd.ToInt32();
        pp[8] = 1 /* Windowed */; pp[9] = 1; pp[10] = 75 /* D24S8 */; pp[13] = 0x80000000 /* IMMEDIATE */;
        IntPtr dev;
        int hr = V<D_Create>(d3d, 16)(d3d, 0, 1 /* HAL */, hwnd, 0x40 /* HW VP */ | 0x2 /* FPU_PRESERVE */, pp, out dev);
        if (hr < 0) hr = V<D_Create>(d3d, 16)(d3d, 0, 1, hwnd, 0x20 /* SW VP */ | 0x2, pp, out dev);
        Check(hr >= 0, "CreateDevice windowed, backbuffer " + sw + "x" + sh + " (hr 0x" + hr.ToString("x8") + ")");
        if (hr >= 0)
        {
            IntPtr bb;
            int h2 = V<D_GetBB>(dev, 18)(dev, 0, 0, 0, out bb);
            uint* desc = stackalloc uint[8];
            if (h2 >= 0) { V<D_GetDesc>(bb, 12)(bb, desc); V<D_Release>(bb, 2)(bb); }
            Check(h2 >= 0 && desc[6] == sw && desc[7] == sh, "back buffer is " + desc[6] + "x" + desc[7] + " (1:1 with the screen, no stretch)");
            int c1 = V<D_Clear>(dev, 43)(dev, 0, IntPtr.Zero, 1 | 2, 0xff203040, 1.0f, 0);
            V<D_Scene>(dev, 41)(dev); V<D_Scene>(dev, 42)(dev);
            int p1 = V<D_Present>(dev, 17)(dev, IntPtr.Zero, IntPtr.Zero, IntPtr.Zero, IntPtr.Zero);
            Check(c1 >= 0 && p1 >= 0, "Clear + Present (hr 0x" + p1.ToString("x8") + ")");
            V<D_Release>(dev, 2)(dev);
        }
        DestroyWindow(hwnd);
        V<D_Release>(d3d, 2)(d3d);
    }
}

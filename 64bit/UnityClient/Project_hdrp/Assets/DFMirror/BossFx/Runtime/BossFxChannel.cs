// Reads the pirate boss event lines the Java client appends to %TEMP%\DF64BossFx_<client pid>.log (DfMirrorBossFx.java).
// The client pid: -dfBossFxFile <path> wins (tests); else the process that owns -parentHWND (the game window the player is
// parented into); else the per-PID mirror name (Local\DF64UnityMirror_v1_<pid>); else this process' parent. The file is
// polled (cheap: one length check per frame) and may not exist yet / be truncated by a new client run (read from 0 again).
using System;
using System.Collections.Generic;
using System.IO;
using System.Runtime.InteropServices;
using System.Text;
using UnityEngine;

public sealed class BossFxChannel : IDisposable
{
    public string Path { get; private set; }
    public int LinesRead { get; private set; }
    FileStream fs; long pos; readonly byte[] buf = new byte[16384]; readonly StringBuilder partial = new StringBuilder();
    readonly Decoder dec = Encoding.UTF8.GetDecoder(); readonly char[] chars = new char[16384 + 4];
    float nextOpen;

    public BossFxChannel(string path) { Path = path; }

    public static string DefaultPath()
    {
        var arg = MirrorArgs.Get("-dfBossFxFile");
        if (!string.IsNullOrEmpty(arg)) return arg;
        int pid = ClientPid();
        if (pid <= 0) return null;
        string tmp = Environment.GetEnvironmentVariable("TEMP");
        if (string.IsNullOrEmpty(tmp)) tmp = System.IO.Path.GetTempPath();
        return System.IO.Path.Combine(tmp, "DF64BossFx_" + pid + ".log");
    }

    [DllImport("user32.dll")] static extern uint GetWindowThreadProcessId(IntPtr hwnd, out uint pid);

    public static int ClientPid()
    {
        try
        {
            if (long.TryParse(MirrorArgs.Get("-parentHWND"), out long h) && h != 0)
            {
                GetWindowThreadProcessId(new IntPtr(h), out uint pid);
                if (pid != 0) return (int)pid;
            }
        }
        catch (Exception) { }
        var name = MirrorArgs.Get("-dfMirrorName");
        if (!string.IsNullOrEmpty(name))
        {
            int us = name.LastIndexOf('_');
            if (us >= 0 && int.TryParse(name.Substring(us + 1), out int p) && p > 0) return p;
        }
        return ParentPid();
    }

    // ---- parent process (toolhelp snapshot)
    [StructLayout(LayoutKind.Sequential, CharSet = CharSet.Unicode)]
    struct PROCESSENTRY32W
    {
        public uint dwSize, cntUsage, th32ProcessID; public IntPtr th32DefaultHeapID; public uint th32ModuleID, cntThreads, th32ParentProcessID;
        public int pcPriClassBase; public uint dwFlags; [MarshalAs(UnmanagedType.ByValTStr, SizeConst = 260)] public string szExeFile;
    }
    [DllImport("kernel32.dll", SetLastError = true)] static extern IntPtr CreateToolhelp32Snapshot(uint flags, uint pid);
    [DllImport("kernel32.dll", CharSet = CharSet.Unicode)] static extern bool Process32FirstW(IntPtr snap, ref PROCESSENTRY32W e);
    [DllImport("kernel32.dll", CharSet = CharSet.Unicode)] static extern bool Process32NextW(IntPtr snap, ref PROCESSENTRY32W e);
    [DllImport("kernel32.dll")] static extern bool CloseHandle(IntPtr h);

    static int ParentPid()
    {
        try
        {
            uint me = (uint)System.Diagnostics.Process.GetCurrentProcess().Id;
            IntPtr snap = CreateToolhelp32Snapshot(2 /* TH32CS_SNAPPROCESS */, 0);
            if (snap == IntPtr.Zero || snap == new IntPtr(-1)) return 0;
            try
            {
                var e = new PROCESSENTRY32W { dwSize = (uint)Marshal.SizeOf<PROCESSENTRY32W>() };
                if (Process32FirstW(snap, ref e))
                    do { if (e.th32ProcessID == me) return (int)e.th32ParentProcessID; } while (Process32NextW(snap, ref e));
            }
            finally { CloseHandle(snap); }
        }
        catch (Exception) { }
        return 0;
    }

    /// <summary>New complete lines since the last call (appended to <paramref name="into"/>).</summary>
    public void Poll(List<string> into, float now)
    {
        if (string.IsNullOrEmpty(Path)) return;
        if (fs == null)
        {
            if (now < nextOpen) return;
            nextOpen = now + 1f;
            try
            {
                if (!File.Exists(Path)) return;
                fs = new FileStream(Path, FileMode.Open, FileAccess.Read, FileShare.ReadWrite | FileShare.Delete);
                pos = 0; partial.Length = 0;
                Debug.Log("[DFMirror] boss fx: reading " + Path);
            }
            catch (Exception e) { Debug.LogWarning("[DFMirror] boss fx: cannot open " + Path + ": " + e.Message); fs = null; return; }
        }
        try
        {
            long len = fs.Length;
            if (len < pos) { pos = 0; partial.Length = 0; dec.Reset(); }   // a new client run truncated the file
            if (len == pos) return;
            fs.Position = pos;
            while (pos < len)
            {
                int n = fs.Read(buf, 0, (int)Math.Min(buf.Length, len - pos));
                if (n <= 0) break;
                pos += n;
                int c = dec.GetChars(buf, 0, n, chars, 0);
                partial.Append(chars, 0, c);
            }
            int start = 0; var s = partial.ToString();
            for (int i = 0; i < s.Length; i++)
                if (s[i] == '\n') { var l = s.Substring(start, i - start).TrimEnd('\r'); if (l.Length > 0) { into.Add(l); LinesRead++; } start = i + 1; }
            partial.Remove(0, start);
        }
        catch (Exception e) { Debug.LogWarning("[DFMirror] boss fx: read failed: " + e.Message); Dispose(); }
    }

    public void Dispose() { try { fs?.Dispose(); } catch (Exception) { } fs = null; }
}

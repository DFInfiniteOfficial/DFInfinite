// Workspace paths for every script in this project (runtime and editor). The workspace root is the first folder above
// the Unity project (Application.dataPath's parent; in a built player Builds\<name>\<name>_Data's parent) that holds
// dfi_layout.tsv - the same rule as dfi_paths.ps1 / dfi_paths.py at the workspace root. DFI_ROOT (environment) overrides.
// Layout: README.md "Layout" at the workspace root. No workspace found -> error naming dfi_layout.tsv (no old absolute path).
using System;
using System.IO;
using UnityEngine;

public static class DFPaths
{
    const string Marker = "dfi_layout.tsv";
    static string root, missing;
    static bool logged;

    // The workspace root; throws (and logs once) when there is none.
    public static string Root { get { if (!Found) throw Fail(); return root; } }
    // False when this project / player is not inside a workspace (for optional diagnostics; never logs).
    public static bool Found { get { if (root == null && missing == null) root = FindRoot(out missing); return root != null; } }

    // 64bit\UnityClient: Screenshots, Tools\out, Logs, unity.lock, Builds\Build_*
    public static string UnityClient => Combine(Root, "64bit", "UnityClient");
    public static string Screenshots => Combine(UnityClient, "Screenshots");
    public static string UnityTools => Combine(UnityClient, "Tools");
    public static string ToolsOut => Combine(UnityTools, "out");
    public static string UnityLogs => Combine(UnityClient, "Logs");
    public static string Builds => Combine(UnityClient, "Builds");
    // 64bit\UnityClient\World: Export, Tools, Tools\ref, Reference, Logs, Screenshots
    public static string World => Combine(UnityClient, "World");
    public static string WorldExport => Combine(World, "Export");
    public static string WorldTools => Combine(World, "Tools");
    public static string WorldRef => Combine(WorldTools, "ref");
    public static string WorldReference => Combine(World, "Reference");
    public static string WorldLogs => Combine(World, "Logs");
    public static string WorldScreenshots => Combine(World, "Screenshots");
    // 64bit\Client: data, data_trees_v1, rebuild64
    public static string Client64 => Combine(Root, "64bit", "Client");
    public static string Rebuild64 => Combine(Client64, "rebuild64");
    public static string Data64 => Combine(Client64, "data");
    public static string DataTrees64 => Combine(Client64, "data_trees_v1");
    // 32bit\Client\Game: the 32-bit install (data\dev\dfdata ...)
    public static string Game32 => Combine(Root, "32bit", "Client", "Game");

    public static string Combine(params string[] parts) => Path.Combine(parts);

    // Creates the folder when missing (folders like Logs or Screenshots\<x> are not shipped) and returns it.
    public static string EnsureDir(string dir) { Directory.CreateDirectory(dir); return dir; }

    static string FindRoot(out string why)
    {
        why = null;
        var env = Environment.GetEnvironmentVariable("DFI_ROOT");
        if (!string.IsNullOrWhiteSpace(env))
        {
            if (File.Exists(Path.Combine(env, Marker))) return Path.GetFullPath(env);
            why = $"DFI_ROOT={env} has no {Marker}";
            return null;
        }
        string start;
        try { start = Path.GetDirectoryName(Path.GetFullPath(Application.dataPath)); }
        catch (Exception) { start = Directory.GetCurrentDirectory(); }   // not on the main thread
        for (var d = new DirectoryInfo(start); d != null; d = d.Parent)
            if (File.Exists(Path.Combine(d.FullName, Marker))) return d.FullName;
        why = $"no {Marker} in {start} or any folder above it";
        return null;
    }

    static Exception Fail()
    {
        var msg = $"DFPaths: workspace root not found ({missing}). Keep this Unity project / player inside the workspace (the folder with {Marker}) or set DFI_ROOT to it.";
        if (!logged) { logged = true; Debug.LogError(msg); }
        return new DirectoryNotFoundException(msg);
    }
}

// Renders the standard four screenshots for already-built tiles without rebuilding them.
// Batch: -executeMethod DFWorldShots.Run -dfTiles H06,G25,...
using System;
using System.Linq;

public static class DFWorldShots
{
    public static void Run()
    {
        var args = Environment.GetCommandLineArgs();
        var i = Array.IndexOf(args, "-dfTiles");
        foreach (var t in args[i + 1].Split(',').Select(x => x.Trim().ToUpperInvariant())) DFWorldGen.Screenshots(t);
    }
}

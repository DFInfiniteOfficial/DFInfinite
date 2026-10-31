' Runs a command line with no window and waits for it, so the scheduled task keeps tracking it.
' usage: wscript.exe //B //Nologo hidden.vbs "<command line>"
Set sh = CreateObject("WScript.Shell")
rc = sh.Run(WScript.Arguments(0), 0, True)
WScript.Quit rc

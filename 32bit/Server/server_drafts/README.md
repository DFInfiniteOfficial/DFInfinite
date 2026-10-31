# Server node drafts (Phase 3) - UNTESTED

Windows ports of Aventurine's EU1 cluster configs (`data/dev/dfdata/xml-files/config/cluster/`).
The Windows DLL contains every module named here (strings verified). What is NOT verified yet:
whether `SFClient.exe -c <file>` instantiates them on Windows, whether the Frontend node opens a
window, and whether the Java server mode (SFExecutionStub mode 11) is selected from a config like
these. The native boundary note (`Source/notes/native_boundary_and_wire.md`) answers that.

Order of experiments (each opens at most a console/engine window - run when the screen is free):
1. `cd 32bit\Client\Game\Build\All\Bin && SFClient.exe -c ..\..\..\..\..\Server\server_drafts\frontend_win.xml` (the drafts' paths are relative to Bin)
   Expect `data\frontend_1.log`; look for ConnectionManager/ClientListener lines and `netstat -an | findstr 21000`.
2. Same with `gamelogic_win.xml` (NodeID 300, Java server config `configuration_server_local.xml`).
3. A client pointed at 127.0.0.1:21000 - the client learns the address from the lobby shared-memory
   block (`SFLOBBY_LOGININFO_DATA`), so step 3 needs the launcher work from Phase 5 or a Frida script.

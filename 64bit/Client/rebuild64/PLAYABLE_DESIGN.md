# Playable integration: design spec (HANDOFF item 4)

Written 2026-10-24 (Claude, research session). **Research only.** No code was changed, nothing was built,
run, launched or connected. This file is the only one written. It covers what still blocks "enter the world, walk, see
actors, fight" in a native x64 client, using original evidence. Nothing here is a playable client.

Evidence tags:
- **[D]** disassembly-proven, of the UNPATCHED `Build\All\Bin\sfmiddleware_backup_pre_borderless.dll` (`mw`, image base
  0x00A30000), via `python -I rebuild64/tools/disasm.py`. Marked [D*] when this session re-ran the disassembly itself.
- **[G]** Ghidra pseudocode only (`Source\native\sfmiddleware\functions`, `rg -uu`).
- **[J]** decompiled Java (`Source\java_1048debug`, obfuscated names).
- **[N]** main-build notes (`Source\notes\*.md`), not re-verified here.
- **[I]** inferred.

Main inputs: `Source\notes\native_boundary_and_wire.md` (JNI surface, proxies, wire), `login_sequence.md`,
`client_state_gate.md`, `native_services_impl.md` (request-family inventory), `position_replication.md`,
`proxy_serialization_rules.md`, `ui_overhaul.md`, `java_override_pipeline.md`, `Source\catalog\proxy_table.csv` +
`proxy_wire_fields.csv` (1,716 proxies, 9,236 wire fields with JNI names, signatures, **native struct offsets**,
nullability, `present_if`), and `Source\server_host\src\dfhost\{net,proxy,services}` (the main build's Java ports of
the codec, tested against the real 32-bit client).

---

## 0. The original process architecture (what must be reproduced)

```
java.exe -Djava.library.path=Build/All/Bin -cp [override_ui;]test1048.jar spenefett.SFMainClient     [J, launcher dflaunch.py:278]
  SFMainClient.main: System.loadLibrary("SFMiddleWare"); cze.ams().run(1)                              [J]
    -> sfmiddleware.dll export _Java_spenefett_util_jni_SFJNStub_run@12 (00a69180) -> root 00a34f90     [N, D in note]
       builds Client::ClientApplication (mode -> app+0x14c), runs the application, ExitProcess(0); never returns
       ClientModule ctor 00a35ef0 creates, in this order:                                              [G*]
         ConnectionManager (00a37360), ConnectionEstablisher (00a37420), RouteManager (00a374b0)  [type 1 only]
         MulticastManager (00a37540)                                                               [type 2 only]
         HIDManager, Browser, Java, TimerManager (00a376f0), ClientEngine (00a37780)               [always]
       The ClientEngine is statically linked into the middleware (D3D9 + d3dx9_39, DirectInput8, FMOD Ex 4.24, physics,
       audio, 2D GUI renderer). sfmiddleware imports no SF3DEngine.dll; SF3DEngine.dll / SFClient.exe / SFUI.dll are
       separate tool builds and are not on the client path.                                            [pe_inventory, N]
  sfjniutils.dll (System.loadLibrary("SFJNIUtils") in SFJNIUtils.java:43)                              [J]
```

- **Java hosts the VM; the native side attaches.** JavaModule init `00a5eca0` [D*]: if the bridge has no JNIEnv it creates
  a VM from `<JavaVM><VMOption>` (`00a61e20`, JNI_CreateJavaVM + NativeClassLoader; native-host mode only). With the env
  supplied by `run`, it calls `JNIEnv->GetJavaVM` (slot +0x36c, `00a5ee44`) instead. Then `RegisterNatives` for the 64
  SFJNStub methods (`00a5f760`), then the proxy registry (`00ab4cc0`).
- **Config:** `client.xml` next to the DLL for type 1, `standalone.xml` for type 2 (`00a53d10`) [N]. The workspace copies
  point at `C:\DFStandalone0.31` (archive, log, RequiredNodes, classpath). The rebuild must use its own config file.
- **Frame:** `Modules::Application` tick `00a55560` [G]: MaxFPS sleep (app+0x170), state driver on app+0x150, module ticks
  in registration order. JavaModule tick `00a5cc30` [G] hands the outgoing proxy list (bridge+0x12c) to the ClientModule
  router `00a36d90`. Java's own tick is the callback `SFExecutionStub.tick(SFGameTime)` (`00a5f300` caches it) [N].
- **Application states** [N `client_state_gate.md`]: 0 boot, 1 Initialize, 2 LoadStage1, 3 LoadStage1Done, 4 LoadStage2,
  5 LoadStage2Done, 6 Run, 7 Shutdown. At state 4 the JavaModule calls `SFExecutionStub.initialize(...)` (`00a68420`),
  and Java decides 5 and 6 through `canChangeState`/`changeState`.

---

## 1. JNI / middleware lifecycle

### 1.1 Entry points the Java client binds

| Group | Methods | Evidence |
|---|---|---|
| Export | `SFJNStub.run(int)`. On x64 the JNI name is undecorated `Java_spenefett_util_jni_SFJNStub_run`. The DLL must be named `SFMiddleWare.dll` on `java.library.path`. | [J][N] |
| Messaging (8 queues) | `send(Object[])`, `send(Object[],int)`, `recvMessages` (root proxy 0x188), `recvResponses` (0xc0), `recvAIResponses` (0x465), `recvResourceResponses` (0xba), `recvRenderResponses` (0x124), `recvInputResponses` (0x214), `recvWindowResponses` (0x10), `recvMiddlewareMessages` (0x40), `recvErrorObjects`, `hasProxy`, `tryConvert`, `setProxyDebugLevel`, `setProxyAsserts` | [N, D in note] |
| Lifecycle | `shutdown`, `errorExit`, `setLoadScreenVisible`, `setThreadPriority`, `log`, `setLogRequiredLevel`, `setTimeSource`, `setTimeDriftRate`, `printMemoryStats`, `showOpenFiles` | [N] |
| Files | `fileExists`, `readFile`, `getFileTime`, `fileNameToID`, `idToFileName`, `readConfigurationFile`, `writeConfigurationFile` | [N] |
| Server-ish | `setLoginRequirement`, `disconnectClients`, `sendPosUpdates` (no 1048 caller), `sendMCPosUpdates` (server only) | [N][J] |
| Browser | `browserCreate/Delete/GetStatusText/GetDocumentSize/SetViewport/Navigate/SynthesizeMessage/GetCursorType` | [N] |
| Input / window | `getInputDeviceCount/GUID/Info/ObjectCount/Object`, `readDirectInputEvents`, `readMessageInputEvents`, `acquire/release/isAcquired`, `getWindowState`, `getWindowRect`, `getClientRect`, `getCursorPos`, `setCursorPos`, `getTitle/setTitle`, `isCursorVisible/setCursorVisible`, `getCursorType/setCursorType`, `isApplicationActive`, `isMouseCaptured`, `setNewInputMethod`, `getSystemInfo` | [N]; `setNewInputMethod` writes byte `[*(0198bc60)+0x10]+0x31`, not 0198ddb3 as the note says [D, input research] |
| Unbound | `initialize(int,int,Object)`, `tick()`, `getNodeInfoObjects()`: legacy SFClient.dll path, never registered. Leave them unbound. | [N] |
| SFJNIUtils (12) | base path, registry, sleep, text sizes, clipboard, tick count, 4 mutex ops | **exists in rebuild64** (`native\sfjniutils64.cpp`). Clipboard and registry throw on purpose. |

Callbacks from native into Java: `spenefett/executioncontrol/SFExecutionStub` methods `initialize
(IIILjava/lang/String;Lspenefett/util/SFGameTime;JZIIIII)Z`, `tick(Lspenefett/util/SFGameTime;)V`, `shutdown`,
`canChangeState(I)Z` and `changeState(I)V` [N `00a5f300`; signature J `SFExecutionStub.java:28`].

### 1.2 The proxy layer is data, not hand code

- One proxy class per Java class. The class-to-id key is the `<init>()V` jmethodID. Fields are bound by obfuscated
  name and signature, so the JAR and the tables must come from the same build [N].
- The packet type equals the proxy id. The id that crosses JNI and the wire is the proxy id, not the Java `super(id)`.
  Example: SFObjectMovementRequest is Java 1026-family, but proxy and native dispatch id 0x7a [N].
- Engine requests (`jad` SFRequestBase family, 2D, audio, camera, physics...) are converted with the same proxies and
  handed to the engine request managers (`00a3f900` for the 0x23/0x20e containers) [N].
- `proxy_wire_fields.csv` gives, per proxy, the field order, the JNI signature, the wire kind, nullability, `present_if`
  and **`struct_off`, the native C++ struct offset**. This allows one generic table-driven codec for:
  - fromJava / toJava: JNI Get/Set<Type>Field by cached field ids;
  - writeStream / readStream: wire rules in `proxy_serialization_rules.md`, executable reference
    `dfhost.proxy.ProxyCodec`, 1,632/1,632 round-trips [N];
  - and a native request view at the original offsets, so the existing handlers (`ResourceAssembleSpawnService`,
    `ActorObjectRequests`, `SpawnPlacementService`, `EnvironmentRequestManager`) can take decoded structs.
- **x64 rule:** the native view is an x64 C++ struct, never the 32-bit layout reinterpreted. `struct_off` is evidence for
  field identity only. Wire integers keep their sizes; GUIDs are u64.

### 1.3 What exists vs missing

| Piece | rebuild64 | Missing |
|---|---|---|
| Private x64 JVM load | `bootstrap.cpp` self-test loads `toolchain\jdk8\jre\bin\server\jvm.dll`, original `test1048.jar` classes | A game-mode launcher: `java.exe` (private JDK) with `-cp [override_ui;]test1048.jar spenefett.SFMainClient`, or the native host via `JNI_CreateJavaVM` with the same options, then `run(1)` |
| SFJNIUtils | 12 exports, 1,024 boundary assertions, 135 font measurements matched | Clipboard (chat copy/paste) and a private settings store instead of `getDFRegistryValue` |
| File natives | `SFResourceBridge64.dll` registers fileExists/readFile/fileNameToID/idToFileName; tested | getFileTime, read/writeConfigurationFile (to a private `%APPDATA%`-equivalent under rebuild64), archive FileKeys if packed archives are used |
| SFMiddleWare64 | none | `run` export, 64 RegisterNatives, Application/state machine, module set, JavaModule, the 8 queues, generated proxy registry, log, time source |
| Window | hidden diagnostic windows (`graphics.cpp`) | The game window (engine reads `HKCU\Software\Aventurine\Darkfall` Width/Height/FullScreen [N `client_window_size.md`]: **use a private store, not the owner's live registry key**), message pump, window responses (root 0x10) |

---

## 2. Login / session / network

### 2.1 Sequence (client side)

1. **Server address and credentials do not come from XML.** The launcher writes the shared-memory block
   `SFLOBBY_LOGININFO_DATA` (272 bytes) and sets the event `SFLOBBY_LOGININFO_EVENT` (`Source\launcher\dflaunch.py:244-254`
   [J-py]). Native reader `00a46ec0` [N]:
   - +0x08 CharacterID M (to 2007 @0x40 and app+0xb4)
   - +0x14 Frontend IPv4, network byte order
   - +0x18 port, u32 LE
   - +0x1c token
   - +0x48 account name
   - +0xcc password; SECRET = upper-case hex SHA-1(password) (`00a36450`)
   - `<ServerAddress>` in `client_multiplayer.xml` is dead config [G].
2. **TCP** client. Non-blocking select poller, 4 KB reads (`00a87f30` connect, `00a889e0` send, `00a88df0` recv) [N].
3. **Initialize 2000** (20 bytes) sent from the connection constructor `00a765b0`: `u32 3, u32 0x25, NodeID (app+0x158),
   appType (app+0x14c), appState (app+0x150)` [D]. The peer's Initialize must have proto 3, appVersion 0x25, NodeID ≠ 0,
   appType > 4 and appState 6 (`00a794f0`/`00a76950`) [N].
4. **ConnectionSetupRequest 2007** (108 bytes, `00a77710`) [D]: name[64] from app+0xe0 (an **unbounded strcpy** in the
   original; bound it in x64), u32 @0x40 = app+0xb4, token @0x44 (app+0x114, 0x28 bytes). Connection state becomes 2.
5. **AuthenticationRequest 2009** (16-byte nonce N) → **AuthenticationResponse 2010** with
   `D = SHA1(N | SECRET | N | NAME)` (`00a76f24..00a76fd0`) [D]. N is stored at conn+0x2574 and D at conn+0x2560.
6. **ConnectionSetupResponse 2008** (60 bytes, `00a770c0`) [D]:
   - `keyA = SHA1(R16|NAME|N|SECRET|D)` and `keyB = SHA1(R16|SECRET|N|NAME|D)`, where R16 = response bytes 0..15.
   - Pending output is flushed in plaintext.
   - byte1 bit0 picks the cipher. 0 = RC4 (keyA recv +4, keyB send +0x10c). 1 = Rabbit (keyA +4, keyB +0x60).
   - The cipher goes into socket slot +0xd0 and QuickLZ (0x3ed84-byte state) into +0xcc.
   - @0x34 goes to app+0xb0 ServerNodeID, @0x38 to app+0xbc access level, @0x30 to `00a54df0` (setNodeID), the string
     @0x10 to app+0xc0.
   - State becomes 3; ping timer 200 ms; flush timer 25 ms [N].
7. **FileKey 2011** ×4 (`u8 idx, pad3, char[64]`), passed to the archive (`00a77660`) [N].
8. **Records** [N; codec D in note]:
   - flags 0x80 | 0x20 one-byte type | 0x10 one-byte length | src/dst GUID form bits (00 = 8 bytes, 01 = 6, 11 = absent);
     type u8 or u16 LE (< 0x800); length u8 or **u24 big-endian**, omitted for fixed-size types.
   - Batches ≤ 4500 bytes; send chain QuickLZ → cipher; receive in reverse.
   - QuickLZ is a modified 1.5.0 level 1 with a 100,000-byte streaming buffer, one block per batch.
   - Rabbit has two non-standard details (key fold, extraction order); RC4 is plain.
     Executable references: `Source\server_host\src\dfhost\net\{RecordCodec,QuickLZ,RC4,Rabbit,Handshake}.java`.
9. **States and control:**
   - Client app states 1 → 2 need the RequiredNodes flag (CM+0x78), which only counts atClient. `clientlayout_dfhost.xml`
     must list only `Client` [N].
   - 2004 StateChangeQuery comes from the server; the client replies `u8 ok, u32 state`. Avoid 2005 [N].
   - PingPong 2002 is 17 bytes. TimeSync 2003 (16 bytes) layout is **unknown** [N].
10. **Java login and world entry** [J via `login_sequence.md`, N]:
    - Client 266 `bsu` → 264 `bna` (proxy 485) → Frontend 269 `gxb` / 258 `cmq` (proxy 66).
    - Then 11036 → 11027 → 11028 → 21765 / 281 `htd` (440) → 11033 `brv` (creates the player `dll`) → 2321 → 11037 `eac{faw=1}`, which is "in world".
    - ServerNodeID must equal `300+(M−50000)/10000`.
11. **Positions:**
    - The client sends 20483 `exx` (proxy 799) built from the physics sensor `mq` (16.16 position, quaternion,
      PhysicsStepNumber, stopped), in `ltk.m` [J].
    - Others arrive as PosData type 1 (37 bytes) and are delta-decoded by `00a758e0` into 404 `jwu`, or as 404 directly
      from the dfhost Frontend [N; type 1 / size 0x25 at `00a64790` D].

### 2.2 Which server to target

- **Target: the main build's Java stack `Source\server_host` (dfhost), run as a separate private copy.** It speaks the
  original codec (handshake, RC4/Rabbit, QuickLZ, records, ProxyCodec) and is what the original 32-bit client plays
  against [N]. Its game nodes run the original `test1048.jar` with `dfhost.HostBridge`, a pure-Java SFJNStub replacement,
  and `dfhost.services.NativeServices` (resource/AI/request emulation).
- **Do not use `DFSERVER_ORIGINAL_PROTOCOL`** (C#, about 1,000 lines). Its framing is guessed (length + Java-id opcode),
  with no Initialize, SHA-1, cipher, QuickLZ or proxies. It cannot talk to this client [N, research].
- **Offline first milestone (to verify):** standalone mode `run(2)` (`SFMainStandalone`, `standalone.xml`,
  `esn` SFStandaloneCentralControlUnit) has no ConnectionManager. Messages route locally: destination high u16 0xfff9 goes
  to a local handler, otherwise loop-back into the Java receive queue (`00a36d90`) [N]. It needs no network stack and no
  endpoint. Last recorded original run: it crashed on missing server XML (`achievements.xml`) [N `STATE_OF_THE_WORK.md:607`].
  Whether the main build has since fixed the data is unknown.

### 2.3 Endpoint audit (listed only; nothing contacted)

| File | Endpoint | Kind |
|---|---|---|
| `Build\All\Bin\client.xml`, `standalone.xml`, `client_original_2015.xml` | none, but archive, log, RequiredNodes and classpath paths point into `C:\DFStandalone0.31` | path hazard |
| `Build\All\Bin\client_multiplayer.xml` | 127.0.0.1:21000 (not read by the native) | loopback |
| `data\dev\dfdata\xml-files\config\configuration_client_dfhost.xml` | `BrowserUrlBase` http://203.0.113.10:21080/ | **public, live** |
| `data\dev\dfdata\xml-files\config\cluster\frontend1.xml` | listeners 0.0.0.0:10001/21000/30001/1111/1112; UDP log 172.16.8.6:11001; broadcast 172.16.255.255:10001; plaintext admin accounts | historical LAN (2015) |
| `Source\launcher_qt\delivery.py:64` | https://203.0.113.10:21443/patch/ | **live** |
| `Source\launcher_qt\server_browser.py:34`, `src\dfhost\webgate\MasterAnnouncer.java` | https://203.0.113.10:21900/ master list | **live** (the announcer is opt-in) |
| launcher_qt README | arena 203.0.113.10:22000 | **live** |
| `Source\launcher_qt\launch_logic.py:42-46` | 127.0.0.1, 21000 / +80 / +443 | loopback |
| `Source\launcher\dflaunch.py` | `--host`, port 21000; **hard-codes root `C:/DFStandalone0.31`** (line 261) | user-set; path hazard |
| `Source\server_host\stack.ps1` | Frontend 0.0.0.0:21000 + 31001-31003, nodes 311xx/313xx on 127.0.0.1, clanweb 21080/21443 on all interfaces; **hard-codes `C:\DFStandalone0.31` and its `secrets\`** | must not be run as-is |
| `DFSERVER_ORIGINAL_PROTOCOL\...\GameServer.cs` | `TcpListener(Any, 21000)` | all interfaces |

A private test stack needs:
- a copied stack script with root `C:\DFInfinite64`;
- `-Ddfhost.bind=127.0.0.1` and `-Ddfhost.proxy.catalogDir=C:/DFInfinite64/Source/catalog`;
- non-default ports (21000/21080/31xxx may be the owner's live local stack);
- no `listing.properties` (no master-list announce), and no clanweb (it binds all interfaces);
- a throwaway account rather than `secrets\`;
- `BrowserUrlBase` set to 127.0.0.1;
- the x64 client's own lobby-block writer with `--host 127.0.0.1`. Do not use launcher_qt: it contacts live patch and
  master URLs.

**Owner approval is needed before any of this is started.**

### 2.4 Exists vs missing

- **Nothing network-related exists in rebuild64.**
- To build: lobby reader; TCP select client; connection states 0-3 with ping/pong/TimeSync/FileKey; SHA-1; RC4; Rabbit
  variant; QuickLZ streaming; record codec and batching; RouteManager (own-GUID filter, delivery errors 2012);
  ConnectionManager control packets (2004/2005, 0x36/0xb5/0xe8/0x15e); RequiredNodes; PosData delta decoder → 404; timers.
- The generated proxy table (§1.2) covers all message payloads.

---

## 3. Input, player controller, camera

### 3.1 Input path [J, G]

- **Game path (old GUI):** input travels as engine request/response proxies.
  - Requests root 0x20e `erq`: 527 `gqf` mask (Java sends 127 at startup), 529 `eev` acquire (object list, buffer 4096),
    530 `fyk` release, 531 `kbl`.
  - These go to the HIDManager request list (app+0xb8) via `00a3f900`.
  - Responses root 0x214: 533 `gbv`, 534 `dlk` device infos, 535 `kqy`, 537 `fpn`, 538 `azr`, 539 `gac`,
    541 `cct` (DirectInput datum DeviceObjectIndex/Value/Sequence), 542 `ima` (WM message Message/WParam/LParam/X/Y).
  - Java chain: `SFInputModuleManager` → `ewc` → `asp` → `gze` (SFInputRouterForDarkfall) → `jls` → `jhk`
    (SFGamelogicActionHandler).
- **New GUI path (`UseNewGUI`):** `gzu`/`hhy` call the direct natives (`readDirectInputEvents`, `readMessageInputEvents`,
  `acquire`) and `setNewInputMethod(true)`.
  - SFInputEvent: DeviceGUID, Type (0 Acquired … 4 Button, 5 Axis, 6 POV, 7 Message), TimeStamp, plus the
    DirectInput or message fields.
  - Native records are 0x1c bytes (`00a433d0`, `00a431c0`, `00a68950`).
- **Acquisition modes** (`gze`): DirectInput (playing, cursor hidden), WinMsgQueue (GUI mode), Mixed (text focus)
  [J, N `text_focus_keys.md`].
- **Bindings:**
  - Defaults are hard-coded in `fti.java`: W/A/S/D run, SPACE jump, C crouch, mouse button 0 trigger, button 1 GUI-mode
    toggle, mouse axes rotate.
  - Shipped defaults: `xml-files\client\input\defaultinputsettings.xml` (sensitivity 400, camera speeds).
  - Per-character overrides: `input_persistence.xml` via `writeConfigurationFile`.
- **DirectInput native:** `00a3c5b0` (DirectInput8Create/EnumDevices), device class `00a3a020`, acquire/cooperative level
  `00a3a850` [G].
- **Mouse look:** axis deltas → `jhk` rotation accumulator → `jhk.na()` clamps pitch, sets the camera, sends 2823 `fsc` to
  the player [J].

### 3.2 Player controller: Java sends intent, native physics moves the body [J, G]

- `maa` (SFPlayerMovementHandler) turns key state into movement skills: 4617 `cgs` start, 4619 `kfh` update, 4618 `aow`
  stop, on the local `dll`. Skills: `xml-files\client\skill\s_run/s_walk/s_sprint/s_swim/s_jump/s_climb.xml`.
- `ltk` (SFControllerManagerPlayerClient) owns three controllers:
  - `fei` walk: request `kzf`, Java 3333 → native **0x17e**;
  - `fim` swim: `kf` 3335 → native 0x202;
  - `mu` ladder: `kel` 3339 → native 0x224.
  - Switching is by `xI(1/3/5)` and server message 5121.
- `kzf` action bits: 1 create, 2 delete, 8 direction, 16 jump, 8192 double jump, 16384 sidestep.
- `igp` (3329 → native **0x88** SFPhysicsModifyObject): mode 8 attach controller, 2 MaxVelocity (clamped to 0.1..25),
  4 impulse.
- Native response 0x62f (`emp`) clears CanDoubleJump.
- Speeds are data: `xml-files\gamelogicinfo\creaturemovementspeedlist.xml` (player Walk 2.5, Run 3.7, Strafe 2.8,
  Sprint 5.5, Swim 2.0, SwimFast 3.5) [J data].
- Physics state returns through sensors: 518 `hyz` / 519 `diu`, fields Contact, Stable, LadderContact,
  DistanceFromWaterSurface, WaterContactState... (`010d9130`/`010d9540`) [G].
- The 527 `ijh` sensor → 581 `bcq` → `mq` path feeds the 20483 position report [J].

### 3.3 Camera [J, G]

- `lit` (SFCameraManager) selects controller types. `maa.I()`/`cuC()` choose first or third person [J, N
  `third_person_aim.md`]. `yg` draws first-person hands.
- Requests: 2051 `bjn` create (proxy 113, `cvX` = FOV), 2052 `hnx` sphere/third-person (110), 2053 `gup` (594), 2054 `cxg`
  modify (604, flag 16 = FOV), 2055 `ekt` mount (632), 2056 `dcf` (642), 2057 `jwh` (643), 2058 `ion` free camera (789),
  2059 `ms` (1237), 2048-2050 `aeq`/`fhv`/`kfx`.
- Native: First/Third/Hemispherical/Tank/Animated/SimpleAnimated controllers in `SFCameraRequestManager.cpp` [G].
  **The proxy-to-controller mapping is not established.**
- Crosshair/aim: 518 `fpk` line sweep from the camera → 517 `bxg` [J].

### 3.4 Exists vs missing

- rebuild64 has only `GetAsyncKeyState` panning in the diagnostic viewer and a render-only scene camera.
- Missing: DirectInput/WM capture and the input natives, input proxies 526-542, camera request handlers 2048-2059
  (camera controllers driving the existing scene camera), the controller requests 0x17e/0x202/0x224/0x88 (see §4), and
  the sensors 517/518/519/527.

---

## 4. Physics / collision for walking; 0x7a modes and retire (HANDOFF 1e)

### 4.1 Correction: the "collision-checked" 0x7a modes do not check collision [D*]

Handler `01300200` mode dispatch (re-disassembled this session):

| Mode | Calls | Effect |
|---|---|---|
| 1 / 0x100 | bounds, quaternion check, `01269700` | Lookup in the **all-objects** map (reactivates a retired object [G]); place |
| 2 | bounds, quaternion check, `012e5940` | `012e5940` [D*] adds `cvttss2si(d*65536)` to the integer 16.16 position (`0125cd00`) **and** sets rotation = `D3DXQuaternionMultiply(current, req)` (import `01431302`), then places via `012e5520` |
| 4 | `012e43f0` bounds, quaternion check, `012e5940` | **Same as 2.** No collision. |
| 8 | bounds `012e43f0`, quaternion check, `012e5520`, then physics object vtbl call | Absolute set plus physics reset (`012b19f0` [G]: zero velocities, set previous and current 16.16 position) = teleport |
| 0x10 | bounds, quaternion check, `012e5520` | Absolute set |
| 0x20 | quaternion check, `012e5520` with no position | Rotation only |
| 0x40 / 0x80 | quaternion check, `01431302`, `012e5520` | As implemented |
| other | — | −2 |

- **Unit-quaternion check** `0125e170` [D*]: `|sqrt(x²+y²+z²+w²) − 1| ≤ 1e-4` (constants `015cc904`, `01624378`). It is
  called 8 times in the handler and fails with −1. **rebuild64 lacks it.**
- **Bugs in `rebuild64\native\actor_object_requests.hpp`:**
  - mode 2 drops the rotation composition;
  - translation is float, where the original uses an integer 16.16 add;
  - modes 4/8/0x10/0x20 throw instead of being the cheap operations above;
  - remove-not-found returns −1, where the original returns −5: `0126a580` returns 0xfffffffb and `013008f0` passes it
    through [D*];
  - neither bit set returns 0 [D*].
- **Retire 0x7e bit 0** (`0126a640`, failure "Could not retire the object" at `01300926` [D*]):
  - The object moves from the active to the retired map and keeps its GUID.
  - It detaches the controller (physics type 0x25 with +0xdc set, `012e8df0`), leaves sphere trees +0x14c/+0x150
    (`012e5340`), leaves managers world+0x1a8/+0x1ac (`01275cb0`, `01278e10`), and leaves the simulation
    (`0133bfd0`/`0133c4b0`) [G].
  - With bit 0 set, bit 1 is ignored.
  - Retire needs only an active/retired split plus a "not simulated, not drawn" state now. The simulation unlink comes
    with §4.2.

### 4.2 Native physics needed for walking [G unless noted]

- **SFPhysicsSystem** ctor `0127c980`; simulation object `0133b860` (0xf8 bytes); defaults `0133b930` [D]:
  - gravity (0, −9.80665, 0), step 0.04 s (double);
  - world bounds ±16384 m stored as 16.16;
  - +0x80 = 0.005; +0x14 = 15, +0x18 = 8, +0x28 = 3, +0x2c = 25, +0x38 = 25.0, +0x3c = 15.0 (meanings unknown).
- **Step** `0133d9e0`: controllers (`0133c1f0`), then per dynamics object `0133f460`:
  1. force fields / volume modifiers;
  2. controller vtbl+0x20;
  3. integrate/limit `0136a360`;
  4. collision `0133d380`: sphere-tree sweep `012e5ae0` → `013d9160`, contact solve `0133ec20` (`013d3f10`/`013d48b0`);
  5. controller vtbl+0x24 post-step;
  6. reinsertion `012e5780`.
- **SFPhysicsDynamicsObject** (ctor `01369f30`, type 0x25):

  | Offset | Field | Default |
  |---|---|---|
  | +0x10 | velocity | |
  | +0x2c | 16.16 position | |
  | +0x38 | next velocity | |
  | +0x88 | impulse scale | |
  | +0x90 | contacts | |
  | +0xa4 | PhysicsObjectType | |
  | +0xa8 | MaxVelocity | 4.0 [D] |
  | +0xac | slope limit | 1.2217305 rad (70°) [D], confirming the rebuild's spawn assumption |
  | +0xb0 | force accumulator | |
  | +0xdc | controller | |

- **SFWalkPhysicsController** (vtbl `01611af0`, ctor `012d7410`, 0xc0 bytes; request 0x17e handler `013339b0`):

  | Offset | Field | Default | Mask bit |
  |---|---|---|---|
  | +0x08 | Active | | 4 |
  | +0x3c | PushDir | (0,0,−1) | 8 |
  | +0x48 | Jump | | 0x10 |
  | +0x49 | Sidestep | | 0x4000 |
  | +0x64 | JumpHeight | 1.0 | 0x20 |
  | +0x68 | FallSteeringAcceleration | 2.5 | 0x40 |
  | +0x6c | FallSteeringMaxVelocity | 2.0 | 0x80 |
  | +0x70 | PitchSpeedStartAttenuateAngle | 0.3 | 0x100 |
  | +0x74 | PitchSpeedEndAttenuation | 0.7 | 0x200 |
  | +0x78 | LoosingControlVelocityFactor | 1.2 | 0x400 |
  | +0x7c | TimeFromZeroToMaxSpeed | 0.3 | 0x800 |
  | +0x80 | TimeFromMaxToZeroSpeed | 0.3 | 0x1000 |
  | +0x84 | CanDoubleJump | | 0x2000 |
  | +0x88 | SidestepSpeed | 6.0 | 0x8000 |
  | +0x8c | SidestepAngle | 0.3 | 0x10000 |

  - Defaults: the stores are [D], the name-to-offset mapping is [I] (from the alphabetical reflection list `0100bcd0`).
  - Step `012d7d00`:
    1. Speed ramp.
    2. If grounded (`0125ebf0`: a contact normal within the slope limit of up, or a ≥ 45° contact wedge): sidestep, jump
       `012d7c20`, or walk force `012d7800` (slope test, MaxVelocity × attenuation `013d4e40` × ramp,
       force = (desired − v)/dt, no control above 1.2·MaxVelocity).
    3. Airborne: double jump `012d7c60` or air steer `012d7a80`.
    4. Gravity.
    5. Integrate `0136a120` (`x += v·dt + ½a·dt²`, stored as 16.16).
- **Physics object type bits** (`012b10a0`): 1 Static, 2 Liquid, 4 Waterfall, 8 River, 0x20 Ladder, 0x40 Character,
  0x800 Elevator, ... So the spawn-sweep rejected hit types 2/8/4 are the liquid types.
- **Collision schemes:** Sphere, SphereCollection, AABBTree (0x0c uses the render mesh's index buffer, 0x2c owns its
  geometry), OBB3 and ConvexHull (influence only), Dummy. Three slots per object: Static, Dynamic, AnimatedInfluence.
  There is no heightfield or capsule scheme: terrain is an AABB tree.
- **S18 data:** 2,180 placements / 320 types, all scheme files present. 297 types are AABB (280 of them 0x0c,
  needing the `.sfm` render buffers), 17 sphere, 6 dummy. By placement: Static 2,109, ladder 66, elevator 3, liquid 2
  (`s18_lake_01`, `s18_swamp_01`). Player `hum_m`: sphere collections, R 2.516 [research count, not saved].
- **Water:** liquid physics objects carrying AABB schemes, plus a per-actor `PhysicsInformation/WaterTransition`
  (hum_m Submerged 1.74 / Surface 1.22 / Floating 1.39). Swim state is reported through sensor WaterContactState.
- **rebuild64 has:** the `.sfc` AABB reader (`collision.cpp`); terrain-only `SpawnPlacementService` (its object query
  always says "free"); 671 actor StaticScheme shapes (`reports\actor_collision.json`, DynamicScheme not compiled).
- **Missing:** prop collision (no compiler, no 0x0c binding to `.sfm` buffers); the world sphere trees (+0x14c/+0x150);
  dynamics objects; the 0.04 s fixed-step simulation; the walk/swim/ladder controllers; the contact solver; the physics
  state sensor; liquid volumes.

---

## 5. UI path (original + New UI)

- **All widgets, layout and skins are Java; native draws primitives only.**
  - Chain: `eaf` (SFGuiController) → `how` (2D primitive manager; flush `UQ()` per GUI tick) → `ieo` primitives with dirty
    bits → render out-pipe → `send`. Responses `ny` [J].
  - Native renderer: SF2DSceneManager (`01210be0`, `012113b0`, `01211830`) and SF2DRequestManager (`01314d00`, `013163e0`,
    `01317a20`) inside the middleware, using `D3DXCreateSprite` and `D3DXCreateFontA` (`01250df0`, SFRenderFont 0x5c)
    [G].
  - **Text is rasterized natively** by ID3DXFont (GDI-backed). Java only measures, through SFJNIUtils.
  - SFUI.dll is not on this path.
- **Requests** (Java type / class / proxy id / init function) [J, G]:

  | Type | Class | Proxy | Init |
  |---|---|---|---|
  | 256 | `cld` base | 0x95 | `00ab8430` |
  | 257 | `eep` Text | 0x99 | `00ac6c90` |
  | 258 | `hgg` Scroll | 0x96 | |
  | 259 | `gsw` Sprite | 0x98 | `00ac4a60` |
  | 260 | `aba` Life (1 = delete) | 0x94 | |
  | 261 | `ieg` Font | 0x93 | |
  | 262 | `hrt` SpriteDC (browser) | 0x97 | |
  | 263 | `jk` Cursor | 0x9a | never sent |
  | 264 | `dmu` PolyLine | 0x461 | |
  | 265 | `jog` | 0x62d | purpose unknown |
  | response | `ny` | 0xdb | |

- **Field layouts** [J, G reflection names]:
  - Base `jad`: GUID, owner `ada`, receipts.
  - `cld`: ZPos, Visible, ObjectGUID, GroupID.
  - Text: RequestType modify mask, post-clip rect, Position, RectStop, Color (RGBA, wire order a,b,g,r [N]),
    DisplayMethod (DT_* flags [I]), TheText, FontGUID.
  - Sprite: type mask, Scaling, RotationCenter, Position, Rotation, Color, TextureName (relative to `texture/dds/`),
    clip on/off and rect.
  - Font: face, size, weight, pitch, italic.
  - Clipping is per primitive; there is no scissor stack.
- **Assets:**
  - `data\dev\dfdata\texture\dds\gui\` (6,250 DDS, DXT1/5, no mips; `_s.bmp` hit masks; cursors).
  - New UI art: `gui\dfui\` (DXT5, `manifest.txt`).
  - `xml-files\client\gui\` (colors, language, skill trees).
  - Window layouts persist via `read/writeConfigurationFile`. Fonts are system fonts: Arial, Verdana, Tahoma, Times;
    Segoe UI for the New UI.
- **Cursor:** `setCursorType` indexes 14 HCURSORs at window+0x44 → `SetCursor` [D, note].
- **Browser:** only Journal/Clans/Help/Boards (`cnq` wraps the browser natives). Native `Browser::WebBrowserManager` runs
  out-of-process `SFBrowser.exe` with a shared `SFBrowserBuffer` (1280×1024×4) drawn by 262 [N]. Its URL base is the
  live `BrowserUrlBase`. **Defer it, or stub it to a blank page.**
- **Loading screen:** drawn in Java (`erm`, 259 sprites), toggled by messages 11072/2566. Native `setLoadScreenVisible`
  only sets flags (bridge→+0x2b9, globals `016aa8d0`/`0198dda4`); what reads them is unknown.
- **New UI** (`Source\override_ui`, 165 sources):
  - Loaded by putting the folder **before** `test1048.jar` on a plain class path (no NativeClassLoader) [N].
  - It replaces the theme (`agd`, `kns`, `bcs`, `kcc`, `cvh`, `fna`), browser (`abv`, `cnu`, `bux`), loading (`erm`,
    `lob`), input/focus (`gze`, `jhk`, `lxf`) and about 40 more, and adds `DfUi*` classes.
  - **No new natives** [J]. It uses the same 2D requests, camera 2054 (FOV), `read/writeConfigurationFile`,
    `setLoadScreenVisible`, `shutdown` and `browserSetViewport`. Voice uses JRE `javax.sound` + UDP (main-build voice
    server).
- **Login / character select:** there is no Java login form (credentials come from the lobby block). Character select and
  creation are the lobby GUI (264/262/263 middleware messages) [N].
- **rebuild64:** DDS textures and the D3D9 backend exist (3D only); SFJNIUtils text measurement exists (not compared with
  ID3DXFont output). **Missing:** the 2D scene manager (Z-sorted sprites with tint/scale/rotation/clip, text with DT flags
  and post-clip, a font cache matching D3DX metrics, 2D responses/receipts), cursor table, clipboard, configuration
  files, browser host.

---

## 6. Audio

- **Native:** FMOD Ex statically linked (version check `< 0x42408` in `0124a2f0`, `SFDSRender.cpp`), Ogg Vorbis codec
  `01494b10`. Classes: SFAudioModule, SFAudioRequestManager (dispatch `0131a9e0` "Unknown Audio Request"; 3D `0131add0`;
  Ogg `0131b080`; 2D `0131b850`), SFAudioSceneManager `012cb130`, SFAudioResourceManager `01299790`, SFMicrophone
  listener `0127ca90`, and SFMicrophoneCameraPositionalRelation `01279480` (the listener follows the camera natively [I])
  [G].
- **Java requests** (Java id → proxy):

  | Java id | Class | Proxy | Purpose |
  |---|---|---|---|
  | 1280 | `hrv` | 106 | base |
  | 1280 | `hsw` | 310 | 2D frequency/pan/volume |
  | 1281 | `aec` | 105 | play; command flags 1/2/4/8, looping |
  | 1282 | `ifu` | 108 | Ogg; ResourceName, fade |
  | 1283 | `dcl` | 104 | 3D |
  | 1284 | `ixq` | 107 | microphone create |
  | 1285 | `kge` | 294 | microphone modify |
  | 1287 | `awh` | 309 | life |
  | 1288 | `btv` | 335 | animation audio (deprecated) |
  | — | `aci` / `byn` | 0xb2 / 0x138 | audio resource assemble; response `ll` 0x139 |

- **Assets:** `data\dev\dfdata\audio` (about 5,965 `.wav`, 107 `.ogg`, no `.fsb`) and 396 descriptors in
  `xml\audio\*.xml` (`<SoundInformation ObjectType="2DAUDIO|3DAUDIO" FileName=...>`).
- **rebuild64:** none (its `fmod` hits are the C runtime timer).
- **Implementation choice:** FMOD Ex 4.24 is a 32-bit static library with no x64 build in this workspace. Use an x64
  replacement such as XAudio2 plus an Ogg decoder, reproducing the original request semantics (volume in dB, rolloff
  type, min/max distance, cone, Doppler/distance factors from MicrophoneCreate). This is a **behavioural substitute that
  must be documented as such**; FMOD rolloff curves have to be matched explicitly.
- Audio is not needed for "enter, walk, see, fight". Answer audio resource requests with the original failure/receipt
  rules until then.

---

## 7. Implementation order (large chunks)

Each chunk ends compile-only, under the owner's build-first rule; checks go to "To verify later".

**Chunk A: SFMiddleWare64 shell, proxy layer, JNI lifecycle (blocks everything).**
- `SFMiddleWare.dll` x64:
  - `Java_spenefett_util_jni_SFJNStub_run`;
  - 64 RegisterNatives;
  - Application with the states 0-7 driver and module order ClientModule → (Connection*) → HID → Browser → Java → Timer →
    ClientEngine;
  - JavaModule: GetJavaVM, SFExecutionStub initialize/tick/canChangeState/changeState, the 8 receive queues,
    recvErrorObjects;
  - log, time source (SFGameTime), MaxFPS.
- `tools\compile_proxy_table.py` generates from `Source\catalog\proxy_table.csv` / `proxy_wire_fields.csv` a table-driven
  registry: JNI field-id cache, fromJava/toJava, wire read/write, and decode into x64 request structs.
- Fold `SFResourceBridge64` and the file/config natives into it; private config (`rebuild64\config\client64.xml`) and a
  private settings store instead of HKCU.
- Launcher: private JDK `java.exe` with `-cp [override_ui;]test1048.jar spenefett.SFMainClient` (or SFMainStandalone),
  `java.library.path` = `rebuild64\out\native\Release`.
- Fix `actor_object_requests.hpp` per §4.1 (quaternion check, mode 2 rotation, 16.16 add, modes 4/8/0x10/0x20, −5,
  retire maps).

**Chunk B: engine host. Window, input, request routing into the existing renderer.**
- Game window and message pump, window natives and responses (root 0x10).
- HIDManager (DirectInput8 or Raw Input reproducing the DirectInput datum semantics; WM events for the GUI) with input
  proxies 526-542 and the direct input natives; cursor natives.
- ClientEngine request distributor keyed by proxy id: route the decoded requests to the existing handlers (0xae
  assemble/spawn, 0x1d6 placement, 0x7a/0x7e, environment 0x4c-0x58/0x234, level/resource assemble `kkc`/`adf`,
  animation 1559-family) with original receipts.
- Camera requests 2048-2059 onto the scene camera; the 518 line sweep against terrain/props.
- Result: the Java client drives the world renderer. Target first: standalone `run(2)` offline (no network, no endpoints).

**Chunk C: physics and walking.**
- Sphere-tree world (+0x14c/+0x150), static schemes for terrain and props (compile S18 0x0c AABBs from `.sfm` buffers,
  spheres), dynamics objects, the 0.04 s fixed step, contact sweep/solve (recover `012e5ae0`/`013d9160`/`0133ec20`
  first), SFWalkPhysicsController (0x17e) and 0x88 modify, the physics state sensor 518/519 and positional report
  527 → 581 so Java can build 20483 `exx`.
- Then swim 0x202 (liquid volumes) and ladder 0x224, and retire's simulation unlink.
- Result: walk, jump and collide in S18.

**Chunk D: UI.**
- 2D scene manager for 0x93-0x9a, 0x461 (and 0x62d once identified), ID3DXFont-equivalent text (keep D3D9/D3DX for
  parity in this phase), DDS GUI textures, Z/clip/tint rules, 2D responses; clipboard; configuration files.
- Verify with the original GUI first, then `override_ui` on the class path.
- Browser deferred, with the browser natives returning a handle that draws blank.

**Chunk E: network, then combat and audio.**
- Lobby block, TCP, handshake, ciphers, QuickLZ, records, RouteManager, state gate, PosData → 404, timers; client mode
  `run(1)` against a private dfhost copy (§2.3, owner approval first).
- Combat needs no client hit detection: skills 4617/4620 go to the server; the client needs animation requests, missiles
  and special-effect atoms, first-person hands and the 518 sweep (all on Chunk B/C plumbing).
- Audio replacement last.

Dependencies: A → B → (C ∥ D) → E. Fighting a mob needs E (server AI, combat rules) unless standalone mode runs them
locally.

---

## 8. To verify later

1. Standalone `run(2)` viability: does `standalone.xml` + `configuration_standalone_agon.xml` reach "in world" with the
   current `data\dev\dfdata` (May 2026 crash on missing `achievements.xml`)? Which server XML is missing?
2. JavaModule/application tick order and when `SFExecutionStub.tick` runs relative to queue fills (`00a55560`,
   `00a5cc30`, `00a5f300`). The exact `initialize` argument order (ServerNodeID position dropped by the decompiler,
   `00a68420`).
3. Where the original creates the window and D3D device (ClientEngine Init) and how `ResolutionWidth/Height` and the HKCU
   key interact (`client_window_size.md` describes it; not re-verified).
4. The generated proxy codec against `dfhost.proxy.ProxyCodec` byte-for-byte for all 1,716 classes; the 873 `present_if`
   predicates; nested-object and array rules.
5. TimeSync 2003 layout and whether `app+0x1c0` gametime needs it; the 2008 string @0x10; the 2007 trigger (manager flag
   +0x20); control packets 0x36/0xb5/0xe8/0x15e; 6-byte GUID form semantics.
6. Rabbit variant and QuickLZ variant against a real capture (none exists; dfhost interoperates with the real client,
   which is indirect evidence) [N].
7. The lobby block offsets (`00a46ec0`) by disassembly.
8. `setNewInputMethod` flag (+0x31) readers versus `DAT_0198ddb3`; meanings of input responses 533/535/537/538 and the
   `gqf` mask 127.
9. Camera proxy → native controller mapping; how 2823 `fsc` rotation reaches physics.
10. Physics: sweep/contact algorithms (`012e5ae0`, `013d9160`, `0133ec20`, `013d3f10`, `013d48b0`, `012e5e60`);
    integrate/limit `0136a360`; jump/air steer `012d7c20`/`012d7c60`/`012d7a80`; attenuation `013d4e40`; walk field
    name-to-offset mapping; simulation fields +0x14..+0x3c; steps per frame; static vs dynamic scheme for the character
    sweep; 0x0c scheme binding to `.sfm` buffers; native ids and producers of sensors 518/519/527; WaterContactState
    enum; 0x88 full layout; world+0x1a8/+0x1ac managers; plane event `012f71c0`.
11. 0x7a mode 8 physics-reset vtbl slot (`012b19f0`) and mode 1 reactivation of retired objects by disassembly (both [G]).
12. 2D: `jog` (265) purpose (maybe handler `01317a20`); DisplayMethod → DT_* mapping; font size → D3DX height; 2D vs 3D
    draw order; SpriteDC reading the browser buffer; `setLoadScreenVisible` readers.
13. Audio: FMOD rolloff/volume curves to reproduce; listener update source (camera relation `01279480`); how audio
    resource responses (`ll` 0x139) gate Java.
14. Whether x64 JDK 8 runs the obfuscated 1048 JAR with the override classes unchanged (the 32-bit client uses its own
    JRE, `-Xmx160m`); `-Xcheck:jni` local-ref warning already noted in PORT_STATUS.
15. Private dfhost copy: confirm every path and port is isolated before any launch (owner approval required).

# Chunk E network: client-side implementation spec (x64 SFMiddleWare)

Written 2026-10-24 (Claude, network-prep session). Spec only: **no client code was changed, nothing was built, no game
client was launched.** The private server it targets was set up and smoke-tested in `rebuild64\server\` (see
`server\README.md` and section 12). Ground truth for "what the server expects" is the main build's Java server host,
copied to `rebuild64\server\src\dfhost\` (classes named below are under that folder), which interoperated with the
real 32-bit client in the main build's live tests.

Evidence tags (per item, also summarised in section 13):
- **[D]** disassembly/Ghidra-observed in the UNPATCHED `Build\All\Bin\sfmiddleware_backup_pre_borderless.dll`
  (as recorded in the main-build notes `Source\notes\transport_impl.md`, `native_boundary_and_wire.md`,
  `client_state_gate.md`, `lobby_shared_memory.md`, `frontend_services_impl.md`), **[G]** read in this session from the
  Ghidra pseudocode `Source\native\sfmiddleware\functions\*.c` only,
- **[L]** seen working against the real 32-bit client in a main-build live test (stated in the server code/notes),
- **[S]** server code is the only evidence (dfhost implements it; the client side is not proven),
- **[T]** confirmed in THIS session with the private server (transport-level probe, not a game client),
- **[I]** inferred.

Main sources: `server\src\dfhost\net\{Handshake,TransportPackets,ServerSideHandshake,FrontendListener,Mangler,RC4,
Rabbit,QuickLZ,Record,RecordCodec}.java`, `dfhost\frontend\{FrontendHost,ClientSession,ConnectionSensors,Msgs,Guid}.java`,
`dfhost\proxy\ProxyCodec.java`, `dfhost\cluster\PosData.java`; notes listed above plus `login_sequence.md`,
`proxy_serialization_rules.md`, `position_replication.md`; `Source\launcher\dflaunch.py` (lobby writer, audited, not run).

---

## 1. Where the client gets server address and credentials: the lobby block

Not from XML: `<ServerAddress>` in `client_multiplayer.xml` is dead config [G]. The native client reads a named
shared-memory block written by the launcher **before** the client process starts.

### 1.1 Objects [D 00a46ec0, G this session]
- File mapping **`SFLOBBY_LOGININFO_DATA`**, 0x110 = 272 bytes: client calls
  `CreateFileMappingA(INVALID_HANDLE_VALUE, NULL, PAGE_READWRITE, 0, 0x110, name)` + `MapViewOfFile(FILE_MAP_ALL_ACCESS)`.
  - `GetLastError() == ERROR_ALREADY_EXISTS` -> the client is the **consumer** (launcher-filled). It accepts the block
    only if `u32 @0x00 == 0x00010000`, then `OpenEventA(EVENT_ALL_ACCESS, FALSE, "SFLOBBY_LOGININFO_EVENT")`; if the
    event does not exist the mapping is dropped (no lobby).
  - Otherwise the client is the creator: it writes the magic itself and creates the event; client startup
    (`00a36450`, test `00a35680`) then **fails the ClientModule init** ("no lobby" = client cannot start in mode 1) [G].
- Event **`SFLOBBY_LOGININFO_EVENT`**, manual-reset. The client does **not wait** on it. On release (`00a46fc0`) the
  consumer calls `SetEvent` and closes its handles: the event is the client's "block consumed" signal back to the
  launcher [G]. Release happens right after startup when lobby `@0x08 != 0`; when `@0x08 == 0` (character creation) the
  mapping stays open until later (`00a36cd0` path on the first 264 bna, [G/I]).

### 1.2 Layout (272 bytes, little-endian unless stated) [D; field use G this session]
| Off | Size | Client use | Value for our launcher |
|---|---|---|---|
| 0x00 | u32 | magic, must be `0x00010000` | `0x00010000` |
| 0x04 | u32 | -> app+0xb8 (if non-zero); meaning unknown, never sent | 1 |
| 0x08 | u32 | -> app+0xb4 = **CharacterID M**; sent as 2007 @0x40; Java `charGuid = (M & 0x0fffffff) << 20` = SFGUID(0,M,0); **0 = character-creation mode** | 0 for a new account / to create; else the account's M (50000..0xFFFFF) |
| 0x0c | 4 | unused | 0 |
| 0x10 | u16 | sockaddr_in.sin_family (not read by 1.0) | 2 |
| 0x12 | u16 BE | sin_port (not read by 1.0) | port, network order |
| 0x14 | 4 | **Frontend IPv4, network byte order** (`inet_ntoa`) | `7f 00 00 01` |
| 0x18 | u32 LE | **Frontend port** (the field 1.0 reads) | 46000 (private stack) |
| 0x1c | 44 | string A = **token**, NUL-terminated, cut to 40 chars -> app+0x114 -> 2007 @0x44; empty -> a built-in default string | any short ASCII, e.g. `df64` (server: `clientCheck=off`, unchecked) |
| 0x48 | 132 | string B = **account NAME** -> app+0xe0 -> 2007 name[64] and SHA-1 input | account name (ASCII, <= 63 chars) |
| 0xcc | 68 | string C = **password** (plain text; read twice) -> SECRET = UPPER-hex SHA-1(password) at app+0xfc. The password itself is never sent | contents of `server\local_secrets\dev_password.txt` |

Confidence: magic/mapping/event [D+G]; 0x08/0x14/0x18/A/B/C [D+L] (the dfhost login works with exactly this
convention); 0x04 meaning [unknown, harmless].

### 1.3 x64 client reader (to implement)
- Same API calls and names (64-bit process: the mapping is named and size-fixed, so a 64-bit launcher and a 64-bit
  client share it unchanged; a 32-bit launcher also works).
- Copy the 272 bytes out once; NUL-bound every string to its field size (the original `strcpy`s name into a 64-byte
  2007 field unbounded: bound it, keep <= 63 chars + NUL).
- Store: `app.characterId = @0x08`, `app.lobbyId4 = @0x04`, address/port, token(40), name, `secret =
  hexUpper(sha1(password))` (wipe the password copy after hashing).
- Release (SetEvent + close) after reading when M != 0; keep it until the first 264 when M == 0 [I: keeping it open is
  harmless].

### 1.4 How our private launcher fills it (for `rebuild64\server`)
Write a NEW x64 launcher (e.g. `rebuild64\tools\lobby64.py` or C++; owned by the client agent) - do **not** run
`Source\launcher\dflaunch.py` (hard-codes `C:/DFStandalone0.31`, `HKCU\Software\Aventurine\Darkfall`, `%APPDATA%\Darkfall`)
or `launcher_qt` (contacts 203.0.113.10 patch/master URLs). Steps:
1. Refuse any host other than `127.0.0.1` (hard check, no `gethostbyname` of user input).
2. `CreateFileMappingA(INVALID_HANDLE_VALUE, NULL, PAGE_READWRITE, 0, 0x110, "SFLOBBY_LOGININFO_DATA")`; if it already
   exists, abort (another launcher/client owns it).
3. Fill per the table in 1.2 (zero everything else); `CreateEventA(NULL, TRUE, FALSE, "SFLOBBY_LOGININFO_EVENT")`
   (leave it unsignalled; dflaunch.py signals it immediately, which the client ignores).
4. Start the x64 client (`tools\launch_client64.ps1` client mode `run(1)`), keep the mapping open until the event is
   signalled or the client exits; then close.
5. Password: read `rebuild64\server\local_secrets\dev_password.txt` at launch time; never log it, never pass it on a
   command line.
6. First login with M = 0 (creates a character; the server's 263 akj tells the client the new M and the Frontend stores
   it in `server\state\accounts\accounts.properties` as `account.<name>.characters`). Later logins pass that M at @0x08.

---

## 2. Connection order and states

### 2.1 Application state gate (client) [D client_state_gate.md; L]
- App states: 0 asBoot, 1 asInitialize, 2 asLoadStage1, 3 asLoadStage1Done, 4 asLoadStage2, 5 asLoadStage2Done,
  6 asRun, 7 asShutdown. Auto-advance for appType 1: 1->2->3->4->5->6 when every module agrees.
- **ConnectionManager.changeState(1) starts the TCP connect** (`00a74d90 -> 00a7a940`).
- 1 -> 2 needs: ClientModule "NodeID assigned" flag (set by the 2008 handler via setNodeID) **and**
  `ConnectionManager+0x78` "RequiredNodes satisfied". The client only counts itself (atClient); the RequiredNodes list
  must therefore be empty or `<Node Type="Client" Count="1"/>` (main build: `cluster\clientlayout_dfhost.xml`). In the
  x64 port: treat RequiredNodes as satisfied when the list has only Client entries or is empty; do not invent a peer
  count [D+L].
- States >= 3 need `app+0x1c0` clock-synced (first accepted TimeSync, section 7) [D].
- Java `SFExecutionStub.initialize` runs on entering state 4, with NodeID = 2008 @0x30, ServerNodeID = 2008 @0x34,
  charGuid from lobby M, access level = 2008 @0x38 (must be 0..16, `values()[n]`) [D; arg order I].
- Do not expect 2005 StateChange from the server (dfhost never sends it) [S].

### 2.2 Connection states and wire order [D transport_impl.md 3.1; L; T]
```
client                                          server (dfhost Frontend)
TCP connect 127.0.0.1:46000
-> 2000 Initialize {3, 0x25, NodeID=0, appType=1, appState=1}        <- 2000 Initialize {3, 0x25, NodeID=1, appType=5, appState=6}
   (sent from the connection ctor, before reading)                     (sent on accept, before reading)
   check peer: appVersion 0x25, proto 3, NodeID != 0, appType > 4, appState == 6, else "Server with incorrect node type/state"
   start ping timer (100 ms pre-setup [D]; config ClientInitPingInterval 200)
<-> 2002 Ping/Pong both ways (server pings every 200 ms; answer every ping; at most one own ping outstanding)
<-  2003 TimeSync after each server ping's pong -> first one sets app+0x1c0 ("Started gametime")
-> 2007 ConnectionSetupRequest {name, M, token}   (once; after the clock is synced [L]); stop ping timer; conn state 2
                                                                     <- 2009 AuthenticationRequest {nonce N[16]}
-> 2010 AuthenticationResponse {D = SHA1(N|SECRET|N|NAME|N)}
                                                                        (server asks the gld for the server node, ~30 ms)
                                                                     <- 2008 ConnectionSetupResponse (plaintext)
   on 2008: derive keys; flush queued output IN PLAINTEXT; install cipher + QuickLZ (both directions);
   apply @0x30 NodeID (setNodeID -> JVM / GUIDs), @0x34 ServerNodeID, @0x38 access, @0x10 text; conn state 3;
   ping timer 200 ms; flush timer 25 ms
-> first encrypted record (a ping)              <- 4 x 2011 FileKey (after the client's first encrypted record, or 300 ms)
<-> routed proxy records (RouteManager) from now on; records the server queued for the session follow the FileKeys
```
- Client connection states: 0 (after connect, waits for Initialize), 2 (after 2007), 3 (after 2008). Dispatch
  (`00a76a20`): 2000..2006 always to the connection base; states 0..2: only 2008, 2009, 2011 handled, anything else
  dropped; **state 3: 2011 handled, everything else to RouteManager** (no state 4 needed) [D].
- The server holds no application traffic for the client before 2008 (it drops client app records before setup and
  queues its own until RUNNING) [S].
- Time-outs: config `ClientInitTimeout 120000`, `ClientRunTimeout 300000` (ms) [config, semantics I]. A missing pong
  is not fatal (timeout hook is a bare `ret`) [D].
- Plaintext/encrypted boundary: the original applies the manglers to a whole recv() chunk, so the server never sends
  encrypted bytes in the same TCP segment as 2008 [D/S]. **x64 recommendation:** decode plaintext records one by one
  until the 2008 record has been handled, then pass the *rest of that chunk* through the new cipher/QuickLZ. That is
  compatible with dfhost and more robust than the original [I].

---

## 3. Transport packets 2000..2012 (fixed sizes are not length-prefixed) [D; field meanings as tagged]

| Type | Name | Size | Layout |
|---|---|---|---|
| 2000 | Initialize | 20 | u32 protocol=3, u32 appVersion=0x25, u32 NodeID (app+0x158), u32 appType (app+0x14c), u32 appState (app+0x150) [D] |
| 2001 | FatalError | 128 | char text[128] NUL-terminated (server sends e.g. "Authentication failed", "Login service unavailable", "Character M is not on account X ...", "Account is already connected.") then closes [D/S] |
| 2002 | PingPong | 17 | u8 isPing (1 ping / 0 pong), u32 id, u64 time, u32 extra [D]. Client ping: time = game time since sync (0 before), extra = app+0x190 (real client sends its FPS-like value 492..498). Pong: same id; client pong time = its game time since sync, extra = app+0x190 [G 00a79a20]. |
| 2003 | TimeSync | 16 | u32 pingId, u32 value (= RTT ms measured by the server), u64 time (= the server's ping time) [S layout, G semantics; section 7] |
| 2004 | StateChangeQuery | 5 | u8 (ignored), u32 state; client answers a 2004 from its CM GUID with `u8 canChangeState(state), u32 state` [D] |
| 2005 | StateChange | 12 | u32 target -> app+0x154, u32/u32 earliest time -> app+0x168/0x16c; accepted only from a src GUID with node 1 [D]; avoid |
| 2006 | StateUpdate | 4 | u32 peer app state -> connection+0x68 [D] |
| 2007 | ConnectionSetupRequest | 108 | char name[64] @0, u32 M @0x40, char token[40] @0x44 (NUL-padded) [D+L] |
| 2008 | ConnectionSetupResponse | 60 | bytes 0..15 = R16 (random; **byte 1 bit 0 = cipher: 0 RC4, 1 Rabbit**), char text[32] @0x10 (-> app+0xc0, meaning unknown, dfhost sends ""), u32 @0x30 = client NodeID, u32 @0x34 = ServerNodeID, u32 @0x38 = access level 0..16 [D+L] |
| 2009 | AuthenticationRequest | 16 | nonce N[16] (client stores it at conn+0x2574) [D] |
| 2010 | AuthenticationResponse | 20 | SHA-1 digest D (stored at conn+0x2560) [D] |
| 2011 | FileKey | 68 | u8 index (1..4), 3 pad, char key[64] @4 -> archive key slot (FileManager) [D] |
| 2012 | DeliveryError | variable | RouteManager "no route" notice [D]; layout unknown; dfhost never sends it (it uses Java 270 dky bounces instead) [S] |
| 1 | PosData | variable (37 per entry) | delta-compressed position stream decoded by `00a758e0` into Java 11079 jwu (proxy 404) [D]. **dfhost never sends type 1 to clients**: its Frontend converts PosData into a 404 jwu record (`dfhost.cluster.PosData.toJwuPayload`) [S]. Not needed for the private server; implement later for parity. |

Proxy record types 2..0x7ff: type = proxy id (section 6).

---

## 4. Handshake cryptography [D+L, T]

Inputs: NAME = lobby string B bytes (no NUL); SECRET = 40-char UPPER-case hex of SHA-1(password bytes) (hex digits
'0'+n / '7'+n, i.e. 'A'..'F'); N = 2009 nonce (16); R16 = 2008 bytes 0..15; D = digest (20). Standard SHA-1; strings
hashed without NUL; the hasher is reset between the two keys.
```
D             = SHA1(N | SECRET | N | NAME | N)       <- note the TRAILING N
clientRecvKey = SHA1(R16 | NAME | N | SECRET | D)     (client decrypt key; server encrypts with it)
clientSendKey = SHA1(R16 | SECRET | N | NAME | D)     (client encrypt key; server decrypts with it)
```
- The trailing N in D was found in the main build's live test by brute force from an observed nonce/digest pair
  (`Handshake.authDigest`, comment of 2026-10-20) [L]. The older notes (`lobby_shared_memory.md`,
  `transport_impl.md` 3.3) and `PLAYABLE_DESIGN.md` 2.1 step 5 omit it: **they are wrong; use the formula above.**
- Key placement in the original: RC4 state recv at cipher+4, send at +0x10c; Rabbit recv +4, send +0x60 [D].
- Wrong password -> server sends 2001 "Authentication failed" and closes [S, T-able].
- dfhost tests: `SECRET("") = DA39A3EE5E6B4B0D3255BFEF95601890AFD80709`; `Handshake.deriveKeys`/`authDigest`
  are the reference implementation; reuse their SelfTest vectors (`dfhost.net.SelfTest handshake`).

---

## 5. Manglers: cipher and compression

Chain per socket (3 slots; slot0 unused): **send = QuickLZ, then cipher; receive = cipher, then QuickLZ** [D].
Both null until 2008 (handshake plaintext and uncompressed). One cipher state and one QuickLZ state **per direction,
for the lifetime of the connection** (streaming).

### 5.1 RC4 (dfhost default; what the private server uses) [D+L+T]
Plain RC4: KSA over the 20-byte key (`key[i % 20]`), PRGA, **no discarded keystream**. Reference `RC4.java` (50 lines,
3 KATs in SelfTest).

### 5.2 Rabbit, sfmiddleware variant [D; server-side only tested against itself, never against a real client]
Reference `Rabbit.sfmiddleware(key20)`:
1. Key fold to 16 bytes: `k[i & 15] ^= key[i % 20]` for i < 20 (k[0..3] = key[0..3] ^ key[16..19], k[4..15] = key[4..15]).
2. Standard Rabbit key setup (x/c init, 4 next-state rounds), **no IV setup**.
3. **Deviation 1:** after the 4 rounds: `c[4..7] ^= c[0..3]; c[0..3] ^= c[4..7]` (standard: `c[i] ^= x[(i+4)&7]`).
4. **Deviation 2:** each 16-byte keystream block is extracted **before** advancing (block 0 = post-setup state).
5. Standard next-state, g, extraction formula; bytes little-endian; keystream consumed bytewise across calls.
Regression value: first block for a 20-byte zero key = `2a 02 a1 4b 35 1a dd 02 dc bf 01 ad b5 c2 59 9c` (dfhost's own
implementation, not independent). Enable on the private server with `-Ddfhost.cipher=rabbit` (Frontend property) once RC4 works.

### 5.3 QuickLZ, sfmiddleware variant [D+L+T]
Port `QuickLZ.java` (490 lines; ports of `00a98b60`/`00a98690` compressor, `00a98cf0`/`00a988f0` decompressor):
- QuickLZ 1.5.0 **level 1**, hash table 4096 entries (compressor entry = cache u32 + offset), `hash_counter` validity
  bytes, hash `((fetch >> 12) ^ fetch) & 0xfff`.
- **Streaming buffer 100000** (`QLZ_STREAMING_BUFFER`): blocks reference earlier blocks of the same direction;
  reset thresholds `stream_counter + size - 1 > 99999` (compress) / `< 100000` (decompress); a block larger than the
  buffer takes the non-streaming branch and the stream continues.
- Not stock: the "store uncompressed" test starts at 3/4 of the input; the `same()` run special case is absent.
- Header byte = `0x54 | compressed(1) | (9-byte header ? 2 : 0)`; 9-byte header (u32 compressed size incl. header,
  u32 decompressed size) when input >= 216 bytes, else 3-byte (u8, u8). The decoder ignores the level bits.
- **One QuickLZ block per send batch** (whole encoder batch -> one block).
- Receive: accumulate cipher output; while >= 9 bytes buffered read the header; compressed size 0 or decompressed
  size 0 = error; wait for a complete block; decompress complete blocks in order (blocks span recv chunks).
- Memory-safe decoder checks (offset inside history, match inside output, 4 bytes left before a fetch); on error the
  original logs "Corrupted data stream" and drops the connection.
- Vectors: `abc` -> `55 0c 03 00 00 00 80 61 62 63 00 00`; more in `dfhost.net.SelfTest` (16 QuickLZ cases).
- The original QuickLZ state is 0x3ed84 bytes per mangler [D]; allocate on the heap in x64.

---

## 6. Record framing and batching [D+L+T]

```
flags u8: 0x80 always | 0x40 = type-definition flag (+0x20, 1 for every registered type; ignored by the decoder)
          | 0x20 type is 1 byte (type < 0x100) | 0x10 length is 1 byte (len < 0x100; for fixed types the fixed size decides)
          | bits 3..2 src GUID form | bits 1..0 dst GUID form: 00 = 8 bytes, 01 = 6 bytes, 11 = absent (GUID == 0), 10 = invalid
type  u8 or u16 LE (< 0x800)
len   omitted for fixed-size types (2000..2011); else u8 or **u24 BIG-endian** (hi, mid, lo)
src   8 bytes (u32 lo, u32 hi LE) / 6 bytes (u32 lo, u16) / absent
dst   same
payload
```
- Encoder: GUID absent iff 0; the client always uses the 8-byte form (no registered type has the short flags) [D]; the
  decoder must accept the 6-byte form (drops the node u16: node implied by the link [I]).
- **Batching** (`00a82ca0`): append while `batchLen + payloadLen + 21 <= 4500`; an empty batch takes any record; one
  batch = one QuickLZ block = one socket write sequence (written in <= 0x2000-byte chunks) [D].
- Decoder quirk: the original starts a record only with >= 6 bytes buffered [D]; x64 may decode as soon as the record
  is complete (dfhost does not rely on the quirk).
- Unknown type -> "Undefined type"; any decode failure -> "Corrupted data stream" -> disconnect [D].
- Proxy payload: type = **proxy id** (not the Java id), src = message `gO`, dst = `vj`, payload = proxy
  `writeStream(withHeaderGuids=false)` [D]. Encoding rules: `Source\notes\proxy_serialization_rules.md`; executable
  reference `dfhost.proxy.ProxyCodec` (strings u16 len or `0xFF01`+u32, modified UTF-8; arrays u16 count <= 0xF000;
  nested objects u16 proxy id (0xFFFF = null) + inline header GUIDs + payload; conditional `present_if` fields).
  `rebuild64\native\middleware\proxy_runtime.hpp` already has `writeStream/readStream/encodePacketRecord/
  decodePacketRecord`; byte-compare it with ProxyCodec before relying on it (HANDOFF "To verify later").
- Record types 2000..2012 are fixed-size and may also arrive with GUIDs (e.g. routed 2004 with src/dst) [D].

---

## 7. Ping, Pong, TimeSync and the game clock

### 7.1 What the client does [G 00a79a20 / 00a797c0, this session; L]
- **On a server ping** (isPing=1): reply Pong `{0, id, u64 gameTimeSinceSync (0 if unsynced), u32 app+0x190}` and
  flush; record in a 200-entry ring at conn+0xe8 (0x20 bytes each): `+0 id, +8 u64 the ping's time field, +0x10 u64
  local game time since sync at receipt, +0x18 u64 local monotonic clock in ms (app+0x1a0 / 1000)`; ring-full flag
  conn+0x255c.
- **On a pong** to its own ping: id must match the outstanding id ("Got pong with incorrect identifier" otherwise);
  RTT -> last/min/180-sample stabilized latency (feeds the 268 connection-sensor events), warn if > 500 ms; after 20
  pongs a vtable hook fires (+0x14, purpose unknown); store the pong's `extra` at conn+0x20.
- **On TimeSync {pingId, value, time}:** ignored if own NodeID != 0 and own NodeID < peer NodeID ("Ignoring timesync").
  Otherwise find the ring entry with `id == pingId && time == entry.time`; then
  `gameTime = entry.time + value/2 + (nowMs - entry.recvMs)` (u64);
  if `app+0x1c0 == 0` -> **start the game clock** (`00a56010`, logs "Started gametime", sets app+0x1c0) else adjust it
  (`00a55fc0`). Zero result is ignored.
- Java `SFGameTime.TotalTime` = this game time / 1000 (the Frontend connection clock in ms) [S: ServerSideHandshake.clockMillis].
  Server timestamps sent to the client are already mapped onto it by dfhost.

### 7.2 What the server does [S, T]
dfhost `ServerSideHandshake`: sends its own ping every 200 ms from the client's Initialize on (one outstanding,
time = ms since accept), answers every client ping with a pong (time = ms since accept), and after each pong to its
own ping sends `TimeSync{pingId, rtt, thatPingTime}`. Probe log: "server ping 1 answered in 299 ms -> TimeSync".

Confidence: TimeSync layout [S/G, consistent]; that the x64 client must sync before sending 2007 [L: the main build
added server pings + TimeSync because the real client did not send 2007 otherwise].

---

## 8. Java <-> network path inside SFMiddleWare

### 8.1 Outbound (Java -> socket) [D native_boundary_and_wire.md 2.4, 3.5]
1. Java `SFJNStub.send(Object[] [, n])` -> fromJava each element into a proxy record (class -> proxy id via the
   `<init>()V` key) -> JavaModule outgoing list. (x64: exists, `mw_java.cpp`.)
2. JavaModule tick hands the list to `ClientModule::route` (`00a36d90`; x64: `mw_app.cpp`), which routes by root id:
   - roots 0x188 (SFMessageBase) and 0x40 (SFMiddlewareMessage):
     - proxy 0x1e5 (264 bna) with app.characterId == 0 -> also call the lobby hook (`00a36cd0`) [D/G];
     - proxy 0x1b8 (281 htd) -> internal handler (multicast) [D, unrecovered];
     - **appType 1 -> ClientConnectionManager.send (NEW in chunk E)**; standalone keeps loop-back / 0xfff9 local handler;
   - roots 0x23 / 0x20e -> HID; everything else -> ClientEngine (unchanged).
3. ClientConnectionManager (`00a74c90`, `00a35be0`): require a packet definition for the proxy id; payload =
   `writeStream(withHeader=false)`; `Net::Packet(type = proxy id, src = gO, dst = vj)`.
4. **Local delivery first** [D/I]: if dst == the CM GUID `(NodeID, 1800, 2)` (= `{lo 0x70800002, hi NodeID<<16}`),
   hand it to the CM control handler (8.3) instead of the socket. Everything else goes to the single Frontend
   connection's queue (the client has one connection; RouteManager table = that link) [I].
5. Connection queue -> batch (6) -> QuickLZ -> cipher -> `send`. Flush on the 25 ms flush timer and after control
   replies [D]. Pre-2008 traffic is only transport packets.

### 8.2 Inbound (socket -> Java) [D 3.5]
1. Non-blocking select poller, 4 KB `recv` -> cipher -> QuickLZ -> record decoder.
2. Connection dispatch (`00a76a20`, section 2.2). In state 3, non-transport records -> RouteManager (`00a85190`).
3. RouteManager: drop records whose dst node != own NodeID ("Received a packet not for me") [D]; dst == CM GUID or the
   CM-handled types (2004, 2005, proxies 0x36 bsu/266, 0xb5 lro/279, 0xe8 kvj/280, 0x15e dsw/273) -> CM handler
   (`00a7c690`) [D]; type 1 PosData -> decoder `00a758e0` -> synthesized 404 jwu [D] (not used by dfhost).
4. PacketConverter (`00a7e220`/`00a75370`): create proxy by type, `readStream(withHeader=false)`, copy header src/dst
   into gO/vj [D].
5. `JavaModule::post` (`00a644c0`): toJava -> queue by root -> `recvMessages()` (0x188) / `recvMiddlewareMessages()`
   (0x40) etc. (x64: exists.)
6. The client's own object-space rewrite of foreign GUIDs happens in Java (`SFObjectSpaceManager.yN()`), not natively [D Java].

### 8.3 ConnectionManager local services (client) [D frontend_services_impl.md 2; I for local delivery]
- **266 bsu** (`awN` 0 add / 1 update / 2 delete, `NodeID`, `pt`, `ab`, `cOK` interval ms) from Java `ddz` to
  `(C,1800,2)`: answer **267 fjm** `{pt echoed, ab = new sensor GUID, fm = ok}` (`fm=false` when cOK < 100 or no
  connection; delete keeps fm=false; no answer when the request's from is RESERVED), then every cOK ms **268 dgc**
  `{eqm BPSIn, eqn BPSOut, eqq peer extra (conn+0x20), eqo immediate latency, eqr min latency, ab, eqp stabilized
  latency}`, all -1 when the connection is gone; events go to the request's from GUID. The Java "Ping" display is the
  mean of the last 10 `eqo`. Note: dfhost's Frontend also answers a 266 that arrives on the wire; deliver it locally
  OR forward it, not both [I].
- 279 lro / 280 kvj / 273 dsw: statistics / delay injection / admin commands; log and ignore until needed [D names, I].
- 2004: answer as in section 3 [D].

### 8.4 GUID facts the network layer needs [D/J login_sequence.md 1.2]
- `SFGUID = node:16 | objectSpace:28 | object:20` (node = bits 48..63).
- setNodeID builds client GUIDs `(C,1802,1)`, `(C,1852,0)`, `(C,1853,1)`, `(C,1899,0)`; CM GUID `(C,1800,2)` [D].
- Client native endpoint `(C,1,1)`: Java sends 262 evo (create) and 264 bna (select) there; the **dfhost Frontend**
  consumes 264, stamps AccountID into 262 and forwards it to the gld `(101,8,8)` [S]. So the x64 client must put
  `(C,1,1)` records on the wire (do not consume them locally) [S/I].
- Records from the server for the client have dst node = C (1024..2047 on dfhost).

---

## 9. Login and world entry above the transport (what the server expects) [J login_sequence.md; S FrontendHost; L]

1. Frontend after auth: account lookup/auto-create; M = 2007 @0x40 (0 = create, else must be owned by the account);
   client node C (next free 1024..2047); 269 gxb to the gld -> lf = ServerNodeID; **2008 @0x34 = lf** (must equal
   `jE(M) = 300 + (M-50000)/10000` for existing characters = 300 on the private stack); 258 cmq {connect} to the gld.
2. Client Java after `initialize`: 266 bsu -> `(C,1800,2)`; 264 bna `gQ=(0,M,0)` -> `(C,1,1)`. Creation mode: the
   character creator GUI -> 262 evo -> `(C,1,1)`; wait 263 akj (new M) -> 264 bna again -> 7684 khi to the gld.
3. Server -> client: **11035 ibs** (login result, spawn position, level) -> client loads the level -> **11036 fxc** ->
   **11027 dfu** -> **11028 ffx** -> 11033 brv object creates (player `dll`) -> 2321 lzl data requests ->
   **11037 eac {faw=1}** = "standing in the world". Positions: client sends 20483 exx (proxy 799); others arrive as
   404 jwu.
4. Kick/refusal: 265 fjo to `(C,1800,1)` (consumed natively by the original; x64: log the `ml` reason and treat as
   disconnect [I]); 2001 FatalError at transport level.

---

## 10. Implementation checklist for chunk E (x64)

New files suggested under `rebuild64\native\middleware\` (names are suggestions for the client agent):
1. `net_lobby.cpp/.hpp` - section 1.3.
2. `net_sha1`, `net_rc4`, `net_rabbit`, `net_quicklz` - ports of the dfhost Java classes; unit-test with the dfhost
   SelfTest vectors (source `rebuild64\server\src\dfhost\net\SelfTest.java`; run `java -cp rebuild64\server\classes dfhost.net.SelfTest -v`).
3. `net_record.cpp` - reuse `proxy_runtime` `encodePacketRecord/decodePacketRecord`, add fixed-size transport types,
   6-byte GUID decode, 4500-byte batcher.
4. `net_connection.cpp` - TCP (non-blocking, select or WSAPoll), states 0/2/3, ping/pong/TimeSync ring, handshake,
   mangler install at 2008 with the plaintext flush, FileKeys -> archive keys (x64 reads loose files: log and keep),
   timers 100/200 ms ping, 25 ms flush.
5. `net_route.cpp` - ConnectionManager + RouteManager: RequiredNodes rule, own-node filter, CM local services (8.3),
   2004 reply, outbound routing (8.1 step 4).
6. Hook into `Application`: module order ClientModule -> ConnectionManager -> ConnectionEstablisher -> RouteManager ->
   HID -> Browser -> Java -> Timer -> ClientEngine [D]; `changeState(1)` connects; `assignNodeId` from 2008;
   `clockSynced` from TimeSync; `serverNodeId`, `accessLevel` from 2008.
7. Client config for networked mode: `JavaConfigurationFile` = a PRIVATE copy of `configuration_client_dfhost.xml`
   with `BrowserUrlBase` = `http://127.0.0.1:46080/` (or blank) - the copied file has the **live** `http://203.0.113.10:21080/`;
   RequiredNodes = Client only. Keep everything under `rebuild64\config`.

---

## 11. Private-server login values (for the launcher and first tests)

| Item | Value |
|---|---|
| Frontend | `127.0.0.1:46000` (lobby @0x14 bytes `7f 00 00 01`, @0x18 bytes `b0 b3 00 00` = u32 LE 46000) |
| Account name | any new name (auto-created on first login), e.g. `df64dev`; `df64probe` already exists (AccountID 1, no character) |
| Password | `rebuild64\server\local_secrets\dev_password.txt` (shared dev password, fresh, local only) |
| M (@0x08) | 0 first (creates a character), then the M from `server\state\accounts\accounts.properties` |
| Token | anything (unchecked: `clientCheck=off`) |
| Cipher | RC4 (default); Rabbit via `-Ddfhost.cipher=rabbit` on the Frontend |
| Expected 2008 | NodeID 1024 (first client), ServerNodeID 300, access 0, text "" [T] |
| FileKeys | the 4 keys of `C:\DFInfinite64\Build\All\Bin\standalone.xml` (`Build\All\Bin\client.xml` carries a different set; transport_impl.md 3.8). Archive keys only matter for packed archives. |
| Server logs | `rebuild64\server\logs\frontend.log` (handshake lines per connection), `gld101.log`, `gl300.log` |

---

## 12. Server notes (private stack, this session)

- Components and start/stop: `rebuild64\server\README.md` (`private_stack.ps1 start|stop|status`). Minimal set for
  login + world entry: dbgate (103/104) + stats 102 + GL 300 + gld 101 + Frontend; AI 400 optional (monsters).
- Started once and stopped: every listener `127.0.0.1` (46000-46003, 46101-46106, 46300/46301), no UDP, no
  non-loopback connection; the transport-level probe got through to 2008 + 4 FileKeys [T].
- Write audit after the run: the quarantine folder `server\UNSET_DEFAULT` stayed empty (no legacy default path was
  used). A full `find -newer <start marker>` sweep of `C:\DFInfinite64` outside `rebuild64` (incl. the 16 GB
  `data\dev\dfdata` the game nodes use as cwd) found **no file written**; inside `rebuild64` only `server\`, this file
  and the client agent's own build outputs had changed.
- The C# `DFSERVER_ORIGINAL_PROTOCOL` cannot serve this client (guessed framing, no handshake/cipher/QuickLZ/proxies).

---

## 13. Confidence summary

| Item | Confidence | Basis |
|---|---|---|
| Lobby mapping/event names, size, magic, consumer/creator logic | high | D + G (this session) |
| Lobby offsets 0x08/0x14/0x18/A/B/C | high | D + L |
| Lobby 0x04 meaning; event release timing in creation mode | low | G/I |
| Transport packet sizes 2000..2011 | high | D table + L |
| 2000 checks, 2007 layout, 2008 @0x30/@0x34/@0x38 | high | D + L + T |
| 2008 text @0x10, 2008 @0x34 semantics beyond ServerNodeID | medium | D (field), meaning I |
| Auth digest with trailing N, key derivation, key/direction mapping | high | D + L (brute-forced from a live pair) + T |
| RC4 | high | D + L + T |
| Rabbit variant (fold, 2 deviations) | medium | D only; never run against a real client |
| QuickLZ variant (level 1, 100000 stream, header, one block per batch) | high | D + L + T |
| Record framing, GUID forms, batching rule | high | D + L + T |
| TimeSync layout and the client's game-time formula | medium-high | S + G (this session) + L ("Started gametime") |
| 2007 sent only after the clock is synced | medium | L (behavioural), code path I |
| Ping intervals (100/200 ms, 25 ms flush) vs config 200/500 | medium | D values, config interaction I |
| RouteManager own-node drop, CM-handled proxy ids | high | D |
| Local delivery of `(C,1800,2)` vs wire | medium | D handler exists; I for the RouteManager decision |
| `(C,1,1)` 262/264 must go on the wire | medium | S (Frontend expects them) + I |
| PosData type 1 not needed with dfhost | high | S |
| 2012 DeliveryError layout, 2004/2005 usage by a real Frontend | low | unknown |

---

## 14. To verify later

1. Lobby offsets and the release/SetEvent timing by disassembly of `00a46ec0`, `00a36450`, `00a36cd0`/`00a37930`
   (only Ghidra was read here); meaning of lobby @0x04 (app+0xb8).
2. The x64 client's first real handshake against `rebuild64\server` (frontend.log must show 2007 with the lobby
   name/M/token, "authentication ok", 2008, "client traffic seen", then routed records 266/264).
3. Whether 2007 is gated by the clock-sync flag or by the CM tick flag +0x20 (`00a74e50`); what that flag is.
4. Rabbit variant against the real 32-bit client (dfhost `-Ddfhost.cipher=rabbit`), before trusting the x64 port.
5. QuickLZ x64 port byte-for-byte against `dfhost.net.QuickLZ` on the SelfTest corpus, both directions, across the
   100000 streaming reset.
6. `proxy_runtime` encode/decode byte-compare with `dfhost.proxy.ProxyCodec` for all 1,716 classes incl. 873
   `present_if` predicates (already a HANDOFF item).
7. TimeSync: the "Ignoring timesync" condition (own NodeID vs conn+0x74), ring matching on (id, time), the u64 math;
   whether Java game time must equal the Frontend clock for spell/arrow timing (dfhost maps server times onto it).
8. Ping intervals actually used by the original (disassembly 100/200 ms vs `ClientInitPingInterval 200` /
   `ClientRunPingInterval 500` in client.xml); ClientInitTimeout/ClientRunTimeout semantics.
9. The 20-pong hook (vtable +0x14) and flag +0x255e; pong `extra` (app+0x190) meaning.
10. 2008 @0x10 text use (app+0xc0).
11. Local vs wire handling of 266 bsu at `(C,1800,2)`; 279/280/273 handlers; 0x1b8 htd internal handler; 2012 layout.
12. FileKeys: which set the x64 client needs if it ever reads packed archives (standalone.xml vs client.xml keys).
13. Server side: character creation and world entry through the private stack with a game client; persistence
    across a restart (`private_stack.ps1 stop` is a hard stop without the save-all handshake); the AI node; the missing
    server XML files (`skillmeditation.xml` seen missing in `logs\gl300_console.log.err`).
14. Private client config: copy of `configuration_client_dfhost.xml` with the live `BrowserUrlBase` replaced, and a
    private ClanWeb only if the browser is ever implemented (ClanWebHost binds all interfaces: needs a bind fix first).

# Darkfall 1.0 server host - design (Phase 3), draft 2026-10-20

## Why a "host" and not a rewrite
The Windows client DLL contains no server code (see `Source/notes/native_boundary_and_wire.md` 4.4),
but the **server game logic exists in Java** inside `Build/All/test1048.jar` (SFLoginManager,
SFGamelogicDistributor, SFPlayerObjectServer, SFInventoryServer, persistence workers, webgate...).
In Aventurine's cluster that Java ran on top of a native layer (`dfserver.jar` + Linux natives) which did
three things: transport (TCP, QuickLZ, RC4/Rabbit), proxy (de)serialization of Java objects, and a
message router between nodes. The Java only ever touched that layer through `spenefett.util.jni.SFJNStub`
(and a handful of utility natives). So the plan is to **re-host the existing Java server logic on a new,
pure-Java native layer**: replace `SFJNStub` (and the other native-declaring classes) with Java
implementations that provide queues, routing, the recovered wire codec and the proxy serializer.

## Components
1. **`jnstub`** - a drop-in `spenefett.util.jni.SFJNStub` with identical method signatures, no `native`
   keyword. `send(Object[])` enqueues to the router; `recvMessages()` / `recvMiddlewareMessages()` and
   the other `recv*` return what the router delivered; `tick()` returns an `SFGameTime` driven by our
   clock; `initialize(...)` / `run(mode)` bootstrap the Java `SFExecutionStub` with the **server mode
   (11 = atAIGameLogic)** and call `tick` in a loop; `readFile`/`fileExists`/`readConfigurationFile`
   read `data/dev/dfdata` directly (loose files, lower-cased names); `log` writes to a file;
   render/input/window/browser natives return empty arrays.
   Stubs are also needed for `SFJNIUtils` (mutexes, clipboard, registry, sleep, tick count) and the
   remaining native-declaring classes (list in `Source/notes/content_layout.md` / class_index
   `has_native`).
2. **`proxy`** - reflection-based serializer generated from `Source/catalog/proxy_table.csv`
   (1,716 classes, fields in binding order with JNI signatures) following
   `Source/notes/proxy_serialization_rules.md` (the field-order/encoding rules being verified now):
   Java object -> payload bytes and back, with `gO`/`vj` as header GUIDs and the proxy id as packet type.
3. **`net`** - the Frontend role: TCP listener on 21000; per-connection state machine mirroring
   `Net::ClientToServerConnection` from the server side: Initialize (2000) with appType > 4 and
   appState 6, ConnectionSetupRequest (2007), AuthenticationRequest/Response (2009/2010, SHA-1
   challenge), ConnectionSetupResponse (2008, picks RC4 or Rabbit, then QuickLZ + cipher on both
   directions), FileKey (2011) x4, then routed packets: record framing (flags, type, 1- or 3-byte length,
   header GUIDs) in 4,500-byte batches. QuickLZ, RC4 and Rabbit are small; Java ports exist or are
   quick to write (RC4 ~30 lines, Rabbit ~150, QuickLZ ~400).
4. **`router`** - delivers packets to Java objects by destination GUID (NodeID / ObjectSpace / Object
   bit layout from `spenefett.util.SFGUID`), hands outgoing Java messages to the right client
   connection, and runs the same node topology the standalone uses in-process (client node id 1,
   gamelogic node 3...). The standalone already does exactly this in one process; our host does it
   across sockets.
5. **`persist`** - the Java persistence workers write character XML/DB; start with the standalone's
   file persistence (`xml-files/server/persistence`), add a real DB later.

## Topology decision (2026-10-20 evening, after M1)
The Java node controllers are singletons (`cze.ams()`, static `hip` config), so one JVM runs one node
type. Mirror the cluster with **several host processes**: Frontend host (no game Java: sockets,
handshake, crypto, routing by header GUID), GameLogicDistributor host (mode 10), GameLogic host(s)
(mode 9), AI host (mode 11). **Between our own hosts** the messages are plain Java objects, so the
inter-node transport can be ordinary Java serialization / XStream over TCP - no proxy codec there.
The **proxy codec is needed only at the client edge** (real client <-> whichever host decodes its
packets). Since the Frontend host has no game classes, it forwards raw records to the node host by
destination GUID, and the node host decodes them with the proxy table into Java objects for
`recvMessages()`; outgoing Java objects are encoded by the node host and the Frontend only frames,
compresses and encrypts them per client connection.

## Node-type predicates in the game Java (hip = SFDarkfallConfig, field ieO = mode passed to initialize)
`bqz()` client (1), `bqA()` standalone (2), `bqB()` GameLogic (9), `bqx()` GameLogicDistributor (10),
`bqy()` AI GameLogic (11), `bqC()` StatsServer (15); 3 worldbuilder, 4 admin client, 12 webgate, 20 unknown
extra. Standalone-only code paths (e.g. the SFLoginManager injectors `cgk`/`ipe`) are gated on `bqA()`,
so running the host with mode 9/10/11 takes the real cluster paths. Status 2026-10-20 21:05: mode 9 and
11 boot and tick; mode 10 needs `getNodeInfoObjects()` to return the GameLogic node list.

## Milestones
* M1: host boots the jar in server mode headless (no renderer), reaches `asRun`, ticks, logs.
  Depends on: jnstub stubs; the "standalone-only" asserts in SFLoginManager (`euz.a(ipl)`) handled.
* M2: client connects through the handshake and gets ConnectionSetupResponse + FileKeys (needs
  codec + handshake only, no Java yet). Verifiable with the real client pointed at 127.0.0.1:21000
  via the lobby block (`Source/notes/lobby_shared_memory.md`).
* M3: login (11023 -> 258), character select (7684), world entry message set replayed from a
  standalone session capture; player sees the world.
* M4: two clients see each other.
* M5: persistence, GM commands, admin tooling.

## Language choice
Java (JDK 8 target 1.6 or JDK 17 running the Java-6 bytecode): the game logic is Java, the stub must be
on the same class path, reflection gives the serializer for free, no JNI build step. C#/.NET 9 or Rust
would need a JNI bridge to host the jar. Decision: **Java**, single Gradle-less `javac` build via
`Source/server_host/build.ps1` (to be written), output `server_host.jar`, run with the bundled Java 6
`jre` or JDK 8.

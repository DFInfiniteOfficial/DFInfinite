// Fake DF64 mirror writer for testing the Unity side without the game (pure .NET, no UnityEngine).
// It creates "Local\DF64UnityMirror_v1" exactly like the native client and publishes frames:
// a camera orbiting a centre point looking at it, a time of day, weather and a handful of placeholder actors.
// Used by the editor test (DFMirrorTools.Test), by the player with -dfMirrorFake, and by Tools\fake_writer.ps1 (Add-Type).
using System;

namespace DFMirror
{
    public sealed class MirrorFakeWriter : IDisposable
    {
        // Default: the S18 settlement (densest building cluster in Export\S18\placements.csv), ground ~226 m.
        public double centerX = 2975.8, centerY = 234.0, centerZ = -1698.1;
        public double radius = 160, height = 70, orbitSeconds = 60;
        public float fov = 60, near = 0.3f, far = 4000;
        public uint viewW = 1280, viewH = 720;
        public bool firstPerson;

        readonly MirrorSharedMemory shm;
        readonly byte[] header = new byte[MirrorProtocol.HeaderBytes];
        byte[] actors = new byte[64 * MirrorProtocol.ActorBytes];
        byte[] bones = new byte[64 * MirrorProtocol.BoneBytes];
        byte[] parts = new byte[64 * MirrorProtocol.PartBytes];

        /// <summary>A skinned test character: reference pose of an imported model (MirrorSkeletonDriver.refPos/refRot, bone 0 =
        /// inverse authored quaternion, inches) published like the client would publish its bone poses.</summary>
        public sealed class FakeCharacter
        {
            public string model;          // e.g. "hum_m" -> modelName xml/animations/hum_m.xml
            public uint kind = 2;
            public double x, z;           // world position (y = GroundY)
            public double yOffset;
            public float yawDegrees;      // actor rotation about +Y
            public float[] refPos, refRot; // 3n / 4n floats (x y z w)
            public string[] boneNames;
            public bool animate;          // swing upper arms / thighs about their local X (procedural test motion)
            /// <summary>v1.1 parts published for this character (actorId / actorIndex are filled in by WriteFrame).</summary>
            public readonly System.Collections.Generic.List<MirrorPartState> parts = new System.Collections.Generic.List<MirrorPartState>();
            /// <summary>Attached objects (sourceObjectId of parts) also get their own kind-6 actor entry with reserved bit1, like the client.</summary>
            public bool publishAttachedActors = true;
            /// <summary>v1.4 tests: actor reserved (offset 76; bit0 = first-person camera layer), visibility, absolute height
            /// (NaN = ground + yOffset) and an explicit rotation (xyzw; null = yawDegrees about +Y).</summary>
            public uint reserved;
            public bool visible = true;
            public double y = double.NaN;
            public float[] rotation;
            internal double[] swing;      // per bone test swing (cached from boneNames)
            internal string ModelPath => modelPath != null && modelPathOf == model ? modelPath : (modelPath = "xml/animations/" + (modelPathOf = model) + ".xml");
            string modelPath, modelPathOf;
            internal byte[] encoded; internal int encodedCount, encodedVersion;
            /// <summary>Bump to force re-encoding (the writer caches the encoded records and re-encodes when a cheap hash of the parts changes).</summary>
            public int partsVersion;
        }
        /// <summary>Header minor version written (tests emulate older writers) and the v1.4 camera-layer fields.</summary>
        public uint minorVersion = MirrorProtocol.MinorVersion;
        public float cameraLayerNear;
        /// <summary>v1.5 water fields (written when minorVersion >= 5; slotCount stays 0 = single block).</summary>
        public float waterSurfaceY; public uint waterFlags;
        /// <summary>v1.6 modern ocean fields (written when minorVersion >= 6).</summary>
        public uint oceanMode, oceanSeed, oceanFlags; public float oceanScale; public double oceanWaveTime;
        public uint viewFlags;
        public readonly System.Collections.Generic.List<FakeCharacter> characters = new System.Collections.Generic.List<FakeCharacter>();
        /// <summary>Height above centerY the orbit camera looks at (default 5 m).</summary>
        public double lookHeight = 5;
        /// <summary>AUDIT3 tests: header flag bits OR-ed into every frame (e.g. 64 = bit6 client scene) and the writer's
        /// no-planet sun (sunDirection (0,-1,0), timeOfDay -1).</summary>
        public uint extraFlags; public bool unknownSun;
        /// <summary>HDRP pass 4: send the round-2 planets table the way the native writer does (MIRROR_PROTOCOL.md "Sky planets
        /// table"): strongest planet first; the header sunDirection / timeOfDayHours follow that strongest slot, so at night
        /// they describe a MOON (the hour is derived from the moon's position and reads as daytime); the sun itself is not
        /// in the registry at night (0 = the old clock sun in the header, no table).</summary>
        public int livePlanets;
        /// <summary>HDRP pass 5: replay one "[DFMirror] env: ..." Player.log line (tod, sunDir, sun / amb / fog colours, fog distances,
        /// weather, planets table) instead of the clock environment - what the live client sent, bit for bit.</summary>
        public string replayEnv; float[] replayVals;
        /// <summary>HDRP pass 6, livePlanets: true = the header hour is the pre-pass-6 native derivation from the strongest planet
        /// (a moon at night: exactly 18.00 at midnight); false = the real game clock (the pass 6 native writer).</summary>
        public bool legacyHour;

        /// <summary>Darkfall's sun direction (towards the sun) at a game hour: the orbit phase of environment_driver.hpp
        /// celestialTick (night half 00:00..04:48 at 2.5x, day half 04:48..24:00 at 0.625x), angle 0 = rising at +X.</summary>
        public static void DarkfallSun(double hours, out double x, out double y, out double z)
        {
            double d = (((hours % 24) + 24) % 24) / 24.0, phase = d < 0.2 ? d * 2.5 : 0.5 + (d - 0.2) * 0.625;
            double th = (phase - 0.5) * 2 * Math.PI, c = Math.Cos(th);
            x = 0.995 * c; y = Math.Sin(th); z = -0.0998 * c;
        }

        /// <summary>HDRP pass 6 (proof / tests): parse a "[DFMirror] env: ..." Player.log line into a header and planets table
        /// (light colours are not logged: 1,1,1). False when the line is not an env line.</summary>
        public static bool ParseEnvLine(string line, ref MirrorHeader h, MirrorPlanet[] planets, out int count)
        {
            count = 0;
            var m = System.Text.RegularExpressions.Regex.Match(line ?? "", @"tod ([\d.+-]+) sunDir \(([^)]*)\) sun rgb \(([^)]*)\) amb \(([^)]*)\) fog \(([^)]*)\) ([\d.]+)\.\.([\d.]+) m rain ([\d.]+) snow ([\d.]+) storm ([\d.]+) cloud ([\d.+-]+) planets (\d+):");
            if (!m.Success) return false;
            var ci = System.Globalization.CultureInfo.InvariantCulture;
            float[] V(string s) { var p = s.Split(','); var r = new float[p.Length]; for (int i = 0; i < p.Length; i++) r[i] = float.Parse(p[i], ci); return r; }
            float P(int g) => float.Parse(m.Groups[g].Value, ci);
            var sd = V(m.Groups[2].Value); var sc = V(m.Groups[3].Value); var am = V(m.Groups[4].Value); var fg = V(m.Groups[5].Value);
            h.timeOfDay = P(1); h.sunDirX = sd[0]; h.sunDirY = sd[1]; h.sunDirZ = sd[2];
            h.sunR = sc[0]; h.sunG = sc[1]; h.sunB = sc[2]; h.ambR = am[0]; h.ambG = am[1]; h.ambB = am[2]; h.fogR = fg[0]; h.fogG = fg[1]; h.fogB = fg[2];
            h.fogStart = P(6); h.fogEnd = P(7); h.rain = P(8); h.snow = P(9); h.storm = P(10); h.cloud = P(11);
            foreach (System.Text.RegularExpressions.Match pm in System.Text.RegularExpressions.Regex.Matches(line, @"\[(\d+) kind (\d+) flags (\d+) dir \(([^)]*)\) I ([\d.]+)\]"))
            {
                if (count >= planets.Length) break;
                var d = V(pm.Groups[4].Value);
                planets[count++] = new MirrorPlanet { dirX = d[0], dirY = d[1], dirZ = d[2], angularRadius = 0.2f, colR = 1, colG = 1, colB = 1, colA = 1, lightR = 1, lightG = 1, lightB = 1,
                    intensity = float.Parse(pm.Groups[5].Value, ci), flags = uint.Parse(pm.Groups[3].Value), kind = uint.Parse(pm.Groups[2].Value) };
            }
            return true;
        }
        readonly byte[] planetBytes = new byte[MirrorProtocol.MaxPlanets * MirrorProtocol.PlanetEntryBytes];
        static void PlanetEntry(byte[] b, int o, double dx, double dy, double dz, float radius, float r, float g, float bl, float intensity, uint flags, uint kind)
        {
            Array.Clear(b, o, MirrorProtocol.PlanetEntryBytes);
            F32At(b, o + 0, (float)dx); F32At(b, o + 4, (float)dy); F32At(b, o + 8, (float)dz); F32At(b, o + 12, radius);
            F32At(b, o + 16, (float)-dx); F32At(b, o + 20, (float)-dy); F32At(b, o + 24, (float)-dz); F32At(b, o + 28, 0.2f);
            F32At(b, o + 32, r); F32At(b, o + 36, g); F32At(b, o + 40, bl); F32At(b, o + 44, 1);
            F32At(b, o + 48, r); F32At(b, o + 52, g); F32At(b, o + 56, bl); F32At(b, o + 60, intensity);
            U32At(b, o + 64, flags); U32At(b, o + 68, kind);
        }
        ulong frame;
        readonly System.Collections.Generic.List<ulong> attachedActors = new System.Collections.Generic.List<ulong>();
        readonly System.Collections.Generic.Dictionary<ulong, string> attachedNames = new System.Collections.Generic.Dictionary<ulong, string>();
        readonly System.Collections.Generic.HashSet<ulong> attachedSeen = new System.Collections.Generic.HashSet<ulong>();

        public MirrorFakeWriter(string name = MirrorProtocol.MappingName) { shm = MirrorSharedMemory.Create(name); }

        /// <summary>Camera orbit angle (radians) for a given time; exposed so tests can predict the expected pose.</summary>
        public void CameraPose(double t, out double x, out double y, out double z, out float qx, out float qy, out float qz, out float qw)
        {
            double a = t / orbitSeconds * 2 * Math.PI;
            x = centerX + Math.Sin(a) * radius; z = centerZ - Math.Cos(a) * radius; y = centerY + height;
            double dx = centerX - x, dy = centerY + lookHeight - y, dz = centerZ - z, len = Math.Sqrt(dx * dx + dy * dy + dz * dz);
            double yaw = Math.Atan2(dx, dz), pitch = Math.Asin(-dy / len);
            // Unity Quaternion.Euler(pitch, yaw, 0) = Ry(yaw) * Rx(pitch)
            double cy = Math.Cos(yaw / 2), sy = Math.Sin(yaw / 2), cx = Math.Cos(pitch / 2), sx = Math.Sin(pitch / 2);
            qx = (float)(cy * sx); qy = (float)(sy * cx); qz = (float)(-sy * sx); qw = (float)(cy * cx);
        }

        /// <summary>Publish one frame. hours = 0..24 time of day; weather 0..1; cloud -1 = unknown.</summary>
        public void WriteFrame(double t, float hours, float rain = 0, float snow = 0, float storm = 0, float cloud = -1, int actorCount = 6)
        {
            Array.Clear(header, 0, header.Length);
            U32(0, MirrorProtocol.Magic); U32(4, MirrorProtocol.Version); U32(8, MirrorProtocol.HeaderBytes); U32(12, MirrorProtocol.TotalBytes);
            U64(24, ++frame); F64(32, t); U64(40, 0); U32(48, viewW); U32(52, viewH);
            U32(56, MirrorProtocol.FlagInWorld | (firstPerson ? MirrorProtocol.FlagFirstPerson : 0) | extraFlags);
            CameraPose(t, out double cx, out double cyy, out double cz, out float qx, out float qy, out float qz, out float qw);
            F64(64, cx); F64(72, cyy); F64(80, cz); F32(88, qx); F32(92, qy); F32(96, qz); F32(100, qw);
            F32(104, fov); F32(108, near); F32(112, far); F32(116, hours);

            // sun: rises in the east (+X) at 06:00, highest at 12:00 towards the south (-Z), sets in the west at 18:00
            double a = (hours - 6) / 12.0 * Math.PI;
            double tx = Math.Cos(a), ty = Math.Sin(a) * 0.85, tz = -0.35 * Math.Max(0, Math.Sin(a)) - 0.1, tl = Math.Sqrt(tx * tx + ty * ty + tz * tz);
            F32(120, (float)(-tx / tl)); F32(124, (float)(-ty / tl)); F32(128, (float)(-tz / tl));
            if (unknownSun) { F32(116, -1); F32(120, 0); F32(124, -1); F32(128, 0); }
            int planetCount = 0; double colourDay = -1;
            if (!string.IsNullOrEmpty(replayEnv))
            {
                var m = System.Text.RegularExpressions.Regex.Match(replayEnv, @"tod ([\d.+-]+) sunDir \(([^)]*)\) sun rgb \(([^)]*)\) amb \(([^)]*)\) fog \(([^)]*)\) ([\d.]+)\.\.([\d.]+) m rain ([\d.]+) snow ([\d.]+) storm ([\d.]+) cloud ([\d.+-]+) planets (\d+):");
                if (m.Success)
                {
                    float[] V(string s) { var p = s.Split(','); var r = new float[p.Length]; for (int i = 0; i < p.Length; i++) r[i] = float.Parse(p[i], System.Globalization.CultureInfo.InvariantCulture); return r; }
                    float P(int g) => float.Parse(m.Groups[g].Value, System.Globalization.CultureInfo.InvariantCulture);
                    var sd = V(m.Groups[2].Value); var sc = V(m.Groups[3].Value); var am = V(m.Groups[4].Value); var fg = V(m.Groups[5].Value);
                    F32(116, P(1)); F32(120, sd[0]); F32(124, sd[1]); F32(128, sd[2]);
                    replayVals = new[] { sc[0], sc[1], sc[2], am[0], am[1], am[2], fg[0], fg[1], fg[2], P(6), P(7), P(8), P(9), P(10), P(11) };   // applied after the clock colours below
                    int k = 0;
                    foreach (System.Text.RegularExpressions.Match pm in System.Text.RegularExpressions.Regex.Matches(replayEnv, @"\[(\d+) kind (\d+) flags (\d+) dir \(([^)]*)\) I ([\d.]+)\]"))
                    {
                        if (k >= MirrorProtocol.MaxPlanets) break;
                        var d = V(pm.Groups[4].Value);
                        PlanetEntry(planetBytes, k * MirrorProtocol.PlanetEntryBytes, d[0], d[1], d[2], 0.2f, 1, 1, 1, float.Parse(pm.Groups[5].Value, System.Globalization.CultureInfo.InvariantCulture), uint.Parse(pm.Groups[3].Value), uint.Parse(pm.Groups[2].Value));
                        k++;
                    }
                    planetCount = k;
                    if (planetCount > 0) { U32(MirrorProtocol.O_PlanetCount, (uint)planetCount); U32(MirrorProtocol.O_PlanetTableOffset, 3072); U32(MirrorProtocol.O_PlanetEntryBytes, (uint)MirrorProtocol.PlanetEntryBytes); }
                }
            }
            else if (livePlanets > 0)
            {
                // HDRP pass 6: the native layout on Darkfall's REAL orbit (environment_driver.hpp celestialTick, the JAR's aqk.l):
                // `hours` is the game clock; the sun and the blue moon turn by the orbit phase (night half 00:00..04:48, day half
                // 04:48..24:00), the blue moon opposite the sun in Y/Z; intensities swap at night (sun 0.9 / blue 1.0); red / ghost
                // moons on their own tilted orbits (0.25 / 0.19). Every planet is in the table (visible + active), strongest first.
                // The header sun = the strongest slot; the header hour = the real clock (the pass 6 native writer), or the old
                // derivation from the strongest slot with legacyHour (the live build before pass 6: it read 18.00 all midnight).
                DarkfallSun(hours, out double sx, out double sy, out double sz);
                double dd = (((hours % 24) + 24) % 24) / 24.0; bool nightHalf = dd < 0.2;
                var list = new System.Collections.Generic.List<(double x, double y, double z, float rad, float r, float g, float b, float i, uint kind)>();
                list.Add((sx, sy, sz, 0.26f, 1f, 0.97f, 0.9f, nightHalf ? 0.9f : 1.0f, MirrorProtocol.PlanetKindSun));
                list.Add((sx, -sy, -sz, 0.27f, 0.7f, 0.8f, 1f, nightHalf ? 1.0f : 0.9f, MirrorProtocol.PlanetKindBlueMoon));
                void Moon(double phase, double tilt, float rad, float r, float g, float b, float i, uint kind)
                {
                    double ma = a * 0.93 + phase; double mx = Math.Cos(ma), my = Math.Sin(ma) * 0.8, mz = tilt + 0.3 * Math.Sin(ma * 0.5); double ml = Math.Sqrt(mx * mx + my * my + mz * mz);
                    list.Add((mx / ml, my / ml, mz / ml, rad, r, g, b, i, kind));
                }
                Moon(2.1, -0.35, 0.14f, 1f, 0.6f, 0.5f, 0.25f, MirrorProtocol.PlanetKindRedMoon);
                Moon(4.6, 0.5, 0.13f, 0.8f, 0.9f, 0.9f, 0.19f, MirrorProtocol.PlanetKindGhostMoon);
                list.Sort((p, q) => q.i.CompareTo(p.i));   // highest intensity first (misc::planetSlots order)
                for (int k = 0; k < list.Count && k < MirrorProtocol.MaxPlanets; k++)
                {
                    var p = list[k];
                    uint flags = MirrorProtocol.PlanetVisible | MirrorProtocol.PlanetActive | (p.kind == MirrorProtocol.PlanetKindSun ? MirrorProtocol.PlanetSun : 0u);
                    PlanetEntry(planetBytes, k * MirrorProtocol.PlanetEntryBytes, p.x, p.y, p.z, p.rad, p.r, p.g, p.b, p.i, flags, p.kind);
                }
                planetCount = Math.Min(list.Count, MirrorProtocol.MaxPlanets);
                var s0 = list[0]; F32(120, (float)-s0.x); F32(124, (float)-s0.y); F32(128, (float)-s0.z);
                double ha = Math.Atan2(s0.y, s0.x); double hh = (6.0 + ha * 12.0 / Math.PI) % 24.0; if (hh < 0) hh += 24;
                F32(116, legacyHour ? (float)hh : (float)(((hours % 24) + 24) % 24));
                U32(MirrorProtocol.O_PlanetCount, (uint)planetCount); U32(MirrorProtocol.O_PlanetTableOffset, 3072); U32(MirrorProtocol.O_PlanetEntryBytes, (uint)MirrorProtocol.PlanetEntryBytes);
                // the game's lighting timeline goes to night 18:20..18:40 and to day 05:10..05:30 (sun colours below follow it)
                double hr = dd * 24;
                colourDay = hr >= 5.5 && hr <= 18.0 + 1 / 3.0 ? 1 : hr > 18.0 + 1 / 3.0 && hr < 18.0 + 2 / 3.0 ? 1 - (hr - 18.0 - 1 / 3.0) * 3 : hr > 5.0 + 1 / 6.0 && hr < 5.5 ? (hr - 5.0 - 1 / 6.0) * 3 : 0;
            }
            double elev = ty / tl, day = colourDay >= 0 ? colourDay : Clamp01((elev + 0.05) / 0.3), warm = Clamp01(1 - elev / 0.35);
            float sr = (float)(day * 1.0), sg = (float)(day * (0.95 - 0.35 * warm)), sb = (float)(day * (0.88 - 0.6 * warm));
            F32(132, sr); F32(136, sg); F32(140, sb);
            F32(144, (float)(0.04 + 0.30 * day)); F32(148, (float)(0.05 + 0.33 * day)); F32(152, (float)(0.08 + 0.38 * day));
            F32(156, (float)(0.03 + 0.55 * day)); F32(160, (float)(0.04 + 0.62 * day)); F32(164, (float)(0.07 + 0.66 * day));
            F32(168, 150f); F32(172, (float)(3000 - 2200 * Math.Max(rain, Math.Max(snow, storm))));
            F32(176, rain); F32(180, snow); F32(184, storm); F32(188, cloud);
            if (replayVals != null && !string.IsNullOrEmpty(replayEnv)) for (int ri = 0; ri < 15; ri++) F32(132 + ri * 4, replayVals[ri]);   // HDRP pass 5 replay: the logged colours / fog / weather
            F64(192, centerX); F64(200, centerY); F64(208, centerZ);

            // actors: local player at the centre, others walking a small circle, one skinned test actor with 3 bones
            int need = actorCount + characters.Count;
            foreach (var c in characters) foreach (var pp in c.parts) if (pp.sourceObjectId != 0 && c.publishAttachedActors) need++;
            if (actors.Length < need * MirrorProtocol.ActorBytes) actors = new byte[need * MirrorProtocol.ActorBytes];
            int boneNeed = 3;
            foreach (var c in characters) boneNeed += c.refPos.Length / 3;
            if (bones.Length < boneNeed * MirrorProtocol.BoneBytes) bones = new byte[boneNeed * MirrorProtocol.BoneBytes];
            int n = actorCount;
            int boneBytes = 0;
            for (int i = 0; i < n; i++)
            {
                int o = i * MirrorProtocol.ActorBytes;
                Array.Clear(actors, o, MirrorProtocol.ActorBytes);
                uint kind = i == 0 ? 1u : (uint)(2 + (i - 1) % 5);
                double r = i == 0 ? 0 : 6 + 3 * i, ang = t * 0.3 + i * 1.1;
                double ax = centerX + Math.Sin(ang) * r, az = centerZ + Math.Cos(ang) * r;
                double ay = GroundY(ax, az);
                double yaw = ang + Math.PI / 2;
                U64At(actors, o + 0, 1000 + (ulong)i); U32At(actors, o + 8, kind);
                uint flags = MirrorProtocol.ActorVisible | (i == 1 ? MirrorProtocol.ActorSkinned : 0);
                U32At(actors, o + 12, flags);
                F64At(actors, o + 16, ax); F64At(actors, o + 24, ay); F64At(actors, o + 32, az);
                F32At(actors, o + 40, 0); F32At(actors, o + 44, (float)Math.Sin(yaw / 2)); F32At(actors, o + 48, 0); F32At(actors, o + 52, (float)Math.Cos(yaw / 2));
                F32At(actors, o + 56, 1); F32At(actors, o + 60, 1); F32At(actors, o + 64, 1);
                if (i == 1)
                {
                    U32At(actors, o + 68, 3); U32At(actors, o + 72, (uint)(MirrorProtocol.DefaultBoneDataOffset + boneBytes));
                    for (int b = 0; b < 3; b++)
                    {
                        int bo = boneBytes;
                        F32At(bones, bo + 0, 0); F32At(bones, bo + 4, b * 0.5f); F32At(bones, bo + 8, 0);
                        F32At(bones, bo + 12, 0); F32At(bones, bo + 16, 0); F32At(bones, bo + 20, 0); F32At(bones, bo + 24, 1);
                        F32At(bones, bo + 28, 1); F32At(bones, bo + 32, 1); F32At(bones, bo + 36, 1);
                        boneBytes += MirrorProtocol.BoneBytes;
                    }
                }
                MirrorProtocol.WriteName(actors, o + 80, kind == 1 || kind == 2 ? "human_m_body" : kind == 3 ? "goblin_body" : kind == 4 ? "horse_body" : kind == 5 ? "ship_cog" : "arrow");
            }
            int partCount = 0;
            attachedActors.Clear(); attachedSeen.Clear();
            for (int c = 0; c < characters.Count; c++, n++)
            {
                var ch = characters[c];
                // encoded part records are cached per character (re-encoded when the list changes) - no per-frame allocation
                int pc = ch.parts.Count, ph = ch.partsVersion;
                for (int k = 0; k < pc; k++) { var pk = ch.parts[k]; ph = ph * 31 + (int)pk.flags ^ pk.sourceObjectId.GetHashCode() ^ (pk.meshName?.GetHashCode() ?? 0) ^ pk.attachBone * 7 ^ pk.px.GetHashCode() ^ pk.qx.GetHashCode() ^ pk.textureCount; }
                if (ch.encoded == null || ch.encodedCount != pc || ch.encodedVersion != ph)
                {
                    ch.encoded = new byte[Math.Max(1, pc) * MirrorProtocol.PartBytes];
                    for (int k = 0; k < pc; k++) ch.parts[k].Encode(ch.encoded, k * MirrorProtocol.PartBytes);
                    ch.encodedCount = pc; ch.encodedVersion = ph;
                }
                while ((partCount + pc) * MirrorProtocol.PartBytes > parts.Length) Array.Resize(ref parts, parts.Length * 2);
                for (int k = 0; k < pc; k++)
                {
                    int po = (partCount + k) * MirrorProtocol.PartBytes;
                    Buffer.BlockCopy(ch.encoded, k * MirrorProtocol.PartBytes, parts, po, MirrorProtocol.PartBytes);
                    U64At(parts, po + MirrorProtocol.P_ActorId, 5000 + (ulong)c); U32At(parts, po + MirrorProtocol.P_ActorIndex, (uint)n);
                    ulong src = ch.parts[k].sourceObjectId;
                    if (src != 0 && ch.publishAttachedActors && attachedSeen.Add(src)) attachedActors.Add(src);
                }
                partCount += pc;
                int o = n * MirrorProtocol.ActorBytes, nb = ch.refPos.Length / 3;
                Array.Clear(actors, o, MirrorProtocol.ActorBytes);
                U64At(actors, o + 0, 5000 + (ulong)c); U32At(actors, o + 8, ch.kind);
                U32At(actors, o + 12, (ch.visible ? MirrorProtocol.ActorVisible : 0) | MirrorProtocol.ActorSkinned);
                F64At(actors, o + 16, ch.x); F64At(actors, o + 24, double.IsNaN(ch.y) ? GroundY(ch.x, ch.z) + ch.yOffset : ch.y); F64At(actors, o + 32, ch.z);
                double hy = ch.yawDegrees * Math.PI / 360;
                if (ch.rotation != null) for (int k = 0; k < 4; k++) F32At(actors, o + 40 + 4 * k, ch.rotation[k]);
                else { F32At(actors, o + 40, 0); F32At(actors, o + 44, (float)Math.Sin(hy)); F32At(actors, o + 48, 0); F32At(actors, o + 52, (float)Math.Cos(hy)); }
                U32At(actors, o + 76, ch.reserved);
                F32At(actors, o + 56, 0.0254f); F32At(actors, o + 60, 0.0254f); F32At(actors, o + 64, 0.0254f); // client: object scale * SFAnimationContainer 0.0254
                U32At(actors, o + 68, (uint)nb); U32At(actors, o + 72, (uint)(MirrorProtocol.DefaultBoneDataOffset + boneBytes));
                for (int b = 0; b < nb; b++)
                {
                    float bx = ch.refRot[b * 4], by = ch.refRot[b * 4 + 1], bz = ch.refRot[b * 4 + 2], bw = ch.refRot[b * 4 + 3];
                    if (ch.animate && ch.boneNames != null)
                    {
                        if (ch.swing == null || ch.swing.Length != nb)
                        {
                            ch.swing = new double[nb];
                            for (int k = 0; k < nb; k++)
                            {
                                string nm = ch.boneNames[k] ?? "";
                                ch.swing[k] = nm.EndsWith("LArm1") ? 1 : nm.EndsWith("RArm1") ? -1 : nm.EndsWith("LLeg1") ? -0.7 : nm.EndsWith("RLeg1") ? 0.7 : 0;
                            }
                        }
                        double sw = ch.swing[b];
                        if (sw != 0)
                        {
                            double ang = sw * Math.Sin(t * 3 + c) * 40 * Math.PI / 360; // half angle, local X axis
                            float ax = (float)Math.Sin(ang), aw = (float)Math.Cos(ang);
                            // q * qa (local rotation): (w1 x2 + x1 w2 + y1 z2 - z1 y2, w1 y2 - x1 z2 + y1 w2 + z1 x2, w1 z2 + x1 y2 - y1 x2 + z1 w2, w1 w2 - x1 x2 - y1 y2 - z1 z2) with qa = (ax,0,0,aw)
                            float nx = bw * ax + bx * aw, ny = by * aw + bz * ax, nz = -by * ax + bz * aw, nw = bw * aw - bx * ax;
                            bx = nx; by = ny; bz = nz; bw = nw;
                        }
                    }
                    int bo = boneBytes;
                    F32At(bones, bo + 0, ch.refPos[b * 3]); F32At(bones, bo + 4, ch.refPos[b * 3 + 1]); F32At(bones, bo + 8, ch.refPos[b * 3 + 2]);
                    F32At(bones, bo + 12, bx); F32At(bones, bo + 16, by); F32At(bones, bo + 20, bz); F32At(bones, bo + 24, bw);
                    F32At(bones, bo + 28, 1); F32At(bones, bo + 32, 1); F32At(bones, bo + 36, 1);
                    boneBytes += MirrorProtocol.BoneBytes;
                }
                MirrorProtocol.WriteName(actors, o + 80, ch.ModelPath);
            }
            // attached objects: kind 6 actors flagged "drawn through the parent's parts" (offset 76 bit1), at the origin like a
            // v1.0 reader would get them
            foreach (var id in attachedActors)
            {
                int o = n++ * MirrorProtocol.ActorBytes;
                Array.Clear(actors, o, MirrorProtocol.ActorBytes);
                U64At(actors, o, id); U32At(actors, o + 8, 6); U32At(actors, o + 12, MirrorProtocol.ActorVisible);
                F32At(actors, o + 52, 1); F32At(actors, o + 56, 1); F32At(actors, o + 60, 1); F32At(actors, o + 64, 1);
                U32At(actors, o + 76, MirrorProtocol.ActorPartOfParent);
                if (!attachedNames.TryGetValue(id, out var an)) attachedNames[id] = an = "xml/waw/attached_" + id + ".xml";
                MirrorProtocol.WriteName(actors, o + 80, an);
            }
            U32(216, (uint)n); U32(220, MirrorProtocol.DefaultActorTableOffset);
            U32(224, MirrorProtocol.DefaultBoneDataOffset); U32(228, (uint)boneBytes);
            U32(MirrorProtocol.O_PartCount, (uint)partCount); U32(MirrorProtocol.O_PartTableOffset, MirrorProtocol.DefaultPartTableOffset);
            U32(MirrorProtocol.O_PartBytes, MirrorProtocol.PartBytes); U32(MirrorProtocol.O_MinorVersion, minorVersion);
            if (minorVersion >= 4)
            {
                uint layerActors = 0; foreach (var c in characters) if ((c.reserved & 1) != 0) layerActors++;
                F32(MirrorProtocol.O_CameraLayerNear, cameraLayerNear); U32(MirrorProtocol.O_CameraLayerActors, layerActors); U32(MirrorProtocol.O_ViewFlags, viewFlags);
            }
            if (minorVersion >= 5) { F32(MirrorProtocol.O_WaterSurfaceY, waterSurfaceY); U32(MirrorProtocol.O_WaterFlags, waterFlags); }
            if (minorVersion >= 6) { U32(MirrorProtocol.O_OceanMode, oceanMode); U32(MirrorProtocol.O_OceanSeed, oceanSeed); F32(MirrorProtocol.O_OceanScale, oceanScale); U32(MirrorProtocol.O_OceanFlags, oceanFlags); F64(MirrorProtocol.O_OceanWaveTime, oceanWaveTime); }
            shm.Publish(header, actors, n * MirrorProtocol.ActorBytes, MirrorProtocol.DefaultActorTableOffset, bones, boneBytes, MirrorProtocol.DefaultBoneDataOffset,
                parts, partCount * MirrorProtocol.PartBytes, MirrorProtocol.DefaultPartTableOffset, planetBytes, planetCount * MirrorProtocol.PlanetEntryBytes, 3072);
        }

        /// <summary>Optional ground height callback (the Unity wrapper plugs in a terrain sample); default: centre height.</summary>
        public Func<double, double, double> GroundY = (x, z) => 226.0;

        /// <summary>Mark the block as shutting down (flags bit3), as the client does on exit.</summary>
        public void WriteShutdown()
        {
            U32(56, MirrorProtocol.FlagShuttingDown); U64(24, ++frame);
            shm.Publish(header, actors, 0, MirrorProtocol.DefaultActorTableOffset, bones, 0, MirrorProtocol.DefaultBoneDataOffset);
        }

        public void Dispose() { shm.Dispose(); }

        static double Clamp01(double v) => v < 0 ? 0 : v > 1 ? 1 : v;
        void U32(int o, uint v) => U32At(header, o, v);
        void U64(int o, ulong v) => U64At(header, o, v);
        void F32(int o, float v) => F32At(header, o, v);
        void F64(int o, double v) => F64At(header, o, v);
        // allocation-free little-endian writes (the perf test publishes ~5000 bones per frame)
        static void U32At(byte[] b, int o, uint v) => BitConverter.TryWriteBytes(new Span<byte>(b, o, 4), v);
        static void U64At(byte[] b, int o, ulong v) => BitConverter.TryWriteBytes(new Span<byte>(b, o, 8), v);
        static void F32At(byte[] b, int o, float v) => BitConverter.TryWriteBytes(new Span<byte>(b, o, 4), v);
        static void F64At(byte[] b, int o, double v) => BitConverter.TryWriteBytes(new Span<byte>(b, o, 8), v);
    }
}

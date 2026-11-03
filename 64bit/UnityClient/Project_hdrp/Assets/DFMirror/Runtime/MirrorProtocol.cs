// DF64 Unity scene-mirror protocol v1 (+ minor 1: parts table, minor 2: UI overlay) - constants and decoded frame types.
// Spec: 64bit\UnityClient\MIRROR_PROTOCOL.md (offsets below must match it exactly).
// This file has no UnityEngine dependency so the fake writer (and PowerShell Add-Type tools) can share it.
using System;
using System.Text;

namespace DFMirror
{
    public static class MirrorProtocol
    {
        public const string MappingName = "Local\\DF64UnityMirror_v1";
        public const uint Magic = 0x34364644; // "DF64"
        public const uint Version = 1;
        public const int HeaderBytes = 512;
        public const int TotalBytes = 16777216;
        public const int ActorBytes = 192;
        public const int BoneBytes = 40;
        public const int DefaultActorTableOffset = 4096;
        public const int DefaultBoneDataOffset = 1 << 20;
        public const int ModelNameBytes = 112;

        // header offsets
        public const int O_Magic = 0, O_Version = 4, O_HeaderBytes = 8, O_TotalBytes = 12, O_Seq = 16, O_FrameIndex = 24,
            O_GameTime = 32, O_HostHwnd = 40, O_ViewW = 48, O_ViewH = 52, O_Flags = 56,
            O_CamPos = 64, O_CamRot = 88, O_Fov = 104, O_Near = 108, O_Far = 112, O_TimeOfDay = 116,
            O_SunDir = 120, O_SunColor = 132, O_Ambient = 144, O_FogColor = 156, O_FogStart = 168, O_FogEnd = 172,
            O_Rain = 176, O_Snow = 180, O_Storm = 184, O_Cloud = 188, O_PlayerPos = 192,
            O_ActorCount = 216, O_ActorTableOffset = 220, O_BoneDataOffset = 224, O_BoneDataBytesUsed = 228,
            O_EventCount = 232, O_EventTableOffset = 236,
            // v1.1 (zero in a v1.0 block)
            O_PartCount = 240, O_PartTableOffset = 244, O_PartBytes = 248, O_MinorVersion = 252;

        // v1.1 parts table (MIRROR_PROTOCOL.md "## v1.1 parts")
        public const uint MinorVersion = 4;
        // v1.4 first-person camera layer (MIRROR_PROTOCOL.md "## v1.4 first-person layer"): header 360 f32 near (0.01; 0 = no layer
        // actors), 364 u32 layer actor count, 368 u32 viewFlags (bit0 first-person controller, bit1 visible layer actor near the eye).
        public const int O_CameraLayerNear = 360, O_CameraLayerActors = 364, O_ViewFlags = 368;
        public const uint ViewFirstPersonController = 1, ViewCameraLayerInView = 2;
        public const float CameraLayerNear = 0.01f, CameraLayerInViewMetres = 16f;
        // v1.3 effects block (MIRROR_PROTOCOL.md "## v1.3 effects"): header eventCount = block bytes, eventTableOffset = 12 MiB.
        // Offsets inside the block are absolute block offsets.
        public const uint EffectsMagic = 0x58464644; // "DFFX"
        public const int DefaultEffectsOffset = 12 << 20, EffectsMaxBytes = 2 << 20, EffectsHeaderBytes = 64, EffectBatchBytes = 128, EffectParticleBytes = 48,
            EffectLightBytes = 64, EffectTracerBytes = 64, EffectTracerVertexBytes = 16, EffectDecalBytes = 128, EffectTextureBytes = 72, EffectMeshBytes = 40;
        public const int FX_Magic = 0, FX_Version = 4, FX_BytesUsed = 8, FX_Flags = 12, FX_BatchCount = 16, FX_BatchOffset = 20, FX_ParticleCount = 24, FX_ParticleOffset = 28,
            FX_LightCount = 32, FX_LightOffset = 36, FX_TracerCount = 40, FX_TracerOffset = 44, FX_VertexCount = 48, FX_VertexOffset = 52, FX_DecalCount = 56, FX_DecalOffset = 60;
        public const uint EffectKindQuad = 1, EffectKindExplosion = 2, EffectKindGlow = 3, EffectBlendAlpha = 0, EffectBlendAdditive = 1, EffectBlendPremultiplied = 2;
        public const uint EffectBatchHdr = 1, EffectBatchFog = 2, EffectBatchAlphaTest = 4, EffectsClientDoesNotDraw = 1, EffectLightOuter = 1, EffectLightInner = 2, EffectDecalStaticOnly = 1;
        // v1.2 UI overlay (MIRROR_PROTOCOL.md "## v1.2 UI overlay"): header 256..359, all zero when no UI is shared.
        public const int O_UiMode = 256, O_UiWidth = 260, O_UiHeight = 264, O_UiFormat = 268, O_UiFrameIndex = 272, O_UiAlphaMode = 280,
            O_UiFlags = 284, O_UiPitch = 288, O_UiProcessId = 292, O_UiName = 296, UiNameBytes = 64;
        public const uint UiModeNone = 0, UiModeSharedTexture = 1, UiModeCpu = 2, UiFlagMirrorOnly = 1, UiFlagKeyedMutex = 2, UiFormatBgra8 = 87;
        // v1.2 CPU UI block (uiMode 2): 4096-byte header, slot headers at 64 + i*32 (u64 seq, u64 uiFrameIndex), slot i pixels at 4096 + i*slotBytes.
        public const uint UiBlockMagic = 0x49554644; // "DFUI"
        public const int UiBlockHeader = 4096, UiSlotHeader = 64, UiSlotHeaderBytes = 32, UB_Width = 8, UB_Height = 12, UB_Pitch = 16, UB_Format = 20,
            UB_SlotCount = 24, UB_LatestSlot = 28, UB_SlotBytes = 32;
        public const int PartBytes = 512, DefaultPartTableOffset = 14 << 20, MaxPartTextures = 4, PartTextureBytes = 64, PartTextureNameBytes = 60;
        public const int P_ActorId = 0, P_SourceId = 8, P_ActorIndex = 16, P_Flags = 20, P_Bone = 24, P_PartIndex = 28, P_Pos = 32, P_Rot = 44,
            P_Scale = 60, P_TextureCount = 72, P_MaterialCount = 76, P_Mesh = 80, P_Textures = 192, P_Shader = 448, ShaderNameBytes = 64;
        public const uint PartVisible = 1, PartSkinned = 2, PartAttachedObject = 4, PartBoneAttached = 8;
        /// <summary>Actor reserved (offset 76) bit1: unskinned attachment drawn through its parent's parts.</summary>
        public const uint ActorPartOfParent = 2;

        // actor offsets
        public const int A_Id = 0, A_Kind = 8, A_Flags = 12, A_Pos = 16, A_Rot = 40, A_Scale = 56, A_BoneCount = 68,
            A_BoneOffset = 72, A_Name = 80;

        public const uint FlagInWorld = 1, FlagFirstPerson = 2, FlagUiTexture = 4, FlagShuttingDown = 8, FlagMirrorOnly = 16;
        public const uint ActorVisible = 1, ActorSkinned = 2, ActorDead = 4;

        // v1.5 (MIRROR_PROTOCOL.md "## v1.5 double buffer, extras, two UI textures"): 2 slots of 16 MiB, absolute offsets,
        // control page (not under the seqlock), header 372..467, actor extras (64 B) and part extras (512 B) parallel to the tables
        public const uint FlagRenderLost = 32;
        public const int O_SlotIndex = 372, O_SlotCount = 376, O_SlotBytes = 380, O_MappingBytes = 384, O_ActorExtraOffset = 388, O_ActorExtraBytes = 392,
            O_PartExtraOffset = 396, O_PartExtraBytes = 400, O_SlotSeq = 404, O_WaterSurfaceY = 412, O_WaterFlags = 416, O_LocalCharacterId = 420,
            O_LocalMountId = 428, O_WindowWidth = 436, O_WindowHeight = 440, O_UiGeneration = 444, O_UiTextureCount = 448, O_PublishHz = 452,
            O_WriterProcessId = 456, O_DroppedActors = 460, O_DroppedParts = 464;
        public const int CP_UiFrameLive = 1024, CP_SlotSeq0 = 1088, CP_SlotSeqStride = 64, MaxSlots = 2;
        public const int ActorExtraBytes = 64, PartExtraBytes = 512, PartExtraMaterials = 8, PartExtraMaterialBytes = 40, PX_Materials = 48;
        // v1.6 modern ocean (MIRROR_PROTOCOL.md "## v1.6 modern ocean"): header 480 u32 mode (0 normal / 1 modern), 484 u32 wave seed,
        // 488 f32 amplitude scale, 492 u32 flags (bit0 = wave set valid, bit1 = local character aboard), 496 f64 wave time (s of the server's UTC day).
        // HDRP 2026-11-01: read again (Project_hdrp never had it: Crest drew its own sea while the physics floated swimmers on the formula).
        public const int O_OceanMode = 480, O_OceanSeed = 484, O_OceanScale = 488, O_OceanFlags = 492, O_OceanWaveTime = 496;
        public const uint WaterSurfaceFound = 1, WaterCameraUnder = 2, WaterLocalSwimming = 4, WaterLocalSubmerged = 8;
        public const uint ActorExtraShadow = 1, ActorExtraInWater = 2, ActorExtraSwimming = 4, ActorExtraSubmerged = 8, ActorExtraDead = 16;
        public const uint PartExtraShadow = 1, PartExtraMaterialState = 2, PartExtraGlobalShader = 4;
        // v1.5 round 2 additions (MIRROR_PROTOCOL.md "## v1.5 round 2 additions"; still minor 5, all in reserved space)
        /// <summary>Header flags bit6: the client draws this frame itself (character creator page / Unity player down) and hides
        /// the Unity window; Unity just keeps running.</summary>
        public const uint FlagClientScene = 64;
        /// <summary>Header flags bit7 (2026-10-31): the client's eye is inside the character creator page (zz_charcreator.lvl);
        /// MirrorWorldStreamer loads the creator scene and drops the world tiles meanwhile.</summary>
        public const uint FlagCreatorScene = 128;
        public const uint ActorExtraDowned = 32;
        public const int AX_LifeState = 20;
        public const uint LifeUnknown = 0, LifeAlive = 1, LifeDowned = 2, LifeDead = 3, LifeDead2 = 4;
        /// <summary>Part extras per material +36: shaderUse bits (local diffuse / local ambient / object diffuse / object ambient /
        /// resolved) and the ambient role in bits 8..15.</summary>
        public const int PXM_Ambient = 0, PXM_Diffuse = 16, PXM_Power = 32, PXM_ShaderUse = 36;
        /// <summary>Part extras +368: char[3][48] shaders of materials 1..3 (empty = the part's shaderName).</summary>
        public const int PX_MaterialShaders = 368, PartExtraShaderBytes = 48;
        // v1.7 material shader table (MIRROR_PROTOCOL.md "## v1.7 material shaders"): header 504 u32 absolute offset (0 = none),
        // 508 u16 name count, 510 u16 slots per row (32). Names: count x 64 bytes at the offset; rows at offset + 16384, one per part
        // table entry, slots x u16 = index of material m's effective shader (0xFFFF = no entry).
        public const int O_MaterialShaderOffset = 504, O_MaterialShaderNameCount = 508, O_MaterialShaderSlots = 510;
        public const int MaterialShaderNameBytes = 64, MaxMaterialShaderNames = 256, MaterialShaderSlots = 32, MaterialShaderRowsOffset = 16384,
            MaterialShaderRowBytes = MaterialShaderSlots * 2;
        public const ushort MaterialShaderNone = 0xFFFF;
        public const uint UseLocalDiffuse = 1, UseLocalAmbient = 2, UseObjectDiffuse = 4, UseObjectAmbient = 8, UseResolved = 16;
        public const int RoleNone = 0, RolePainFactor = 1, RoleUvScroll = 2, RoleVOffset = 3, RoleTimedExplosion = 4, RoleInterpolation = 5;
        public static int AmbientRole(uint shaderUse) => (int)((shaderUse >> 8) & 0xff);
        // planets table: header 468 count (0..4), 472 absolute offset (slot base + 3072), 476 entry bytes (80)
        public const int O_PlanetCount = 468, O_PlanetTableOffset = 472, O_PlanetEntryBytes = 476, PlanetEntryBytes = 80, MaxPlanets = 4;
        public const uint PlanetVisible = 1, PlanetActive = 2, PlanetSun = 4;
        public const uint PlanetKindSun = 0, PlanetKindRedMoon = 1, PlanetKindBlueMoon = 2, PlanetKindGhostMoon = 3, PlanetKindOther = 4;

        public static string ReadName(byte[] b, int off) => ReadName(b, off, ModelNameBytes);
        public static string ReadName(byte[] b, int off, int max)
        {
            int n = 0; while (n < max && off + n < b.Length && b[off + n] != 0) n++;
            if (n == 0) return "";
            // Interned by a 64-bit FNV-1a hash of the bytes: the same name is the same string instance every frame, so decoding
            // a frame allocates nothing once its names were seen (2026-10-26 WAVE-B: ~6 strings per part per frame before).
            ulong h = 14695981039346656037UL;
            for (int i = 0; i < n; i++) { h ^= b[off + i]; h *= 1099511628211UL; }
            h ^= (ulong)n << 56;
            lock (names)
            {
                if (names.TryGetValue(h, out var s)) return s;
                if (names.Count > 65536) names.Clear();   // bounded (thousands of distinct names in practice)
                s = Encoding.UTF8.GetString(b, off, n);
                names[h] = s;
                return s;
            }
        }
        static readonly System.Collections.Generic.Dictionary<ulong, string> names = new System.Collections.Generic.Dictionary<ulong, string>();
        public static void WriteName(byte[] b, int off, string s) => WriteName(b, off, s, ModelNameBytes);
        public static void WriteName(byte[] b, int off, string s, int max)
        {
            Array.Clear(b, off, max);
            if (string.IsNullOrEmpty(s)) return;
            if (Encoding.UTF8.GetByteCount(s) <= max - 1) { Encoding.UTF8.GetBytes(s, 0, s.Length, b, off); return; }   // no allocation
            var bytes = Encoding.UTF8.GetBytes(s);
            Buffer.BlockCopy(bytes, 0, b, off, Math.Min(bytes.Length, max - 1));
        }
    }

    public enum ActorKind : uint { Unknown = 0, LocalPlayer = 1, OtherPlayer = 2, Npc = 3, Mount = 4, Ship = 5, Item = 6, FirstPersonBody = 7 }

    /// <summary>One decoded header (plain values, no Unity types).</summary>
    public struct MirrorHeader
    {
        public ulong seq, frameIndex, hostHwnd;
        public double gameTime;
        public uint viewW, viewH, flags;
        public double camX, camY, camZ;
        public float qx, qy, qz, qw, fov, near, far, timeOfDay;
        public float sunDirX, sunDirY, sunDirZ, sunR, sunG, sunB, ambR, ambG, ambB, fogR, fogG, fogB, fogStart, fogEnd;
        public float rain, snow, storm, cloud;
        public double playerX, playerY, playerZ;
        public uint actorCount, actorTableOffset, boneDataOffset, boneDataBytesUsed, eventCount, eventTableOffset;
        public uint partCount, partTableOffset, partBytes, minorVersion; // v1.1
        public float cameraLayerNear; public uint cameraLayerActors, viewFlags; // v1.4
        // v1.5 (all zero from older writers)
        public uint slotIndex, slotCount, slotBytes, mappingBytes, actorExtraOffset, actorExtraBytes, partExtraOffset, partExtraBytes;
        public ulong slotSeq, localCharacterId, localMountId;
        public float waterSurfaceY; public uint waterFlags, windowWidth, windowHeight, uiGeneration, uiTextureCount, publishHz, writerProcessId, droppedActors, droppedParts;
        public bool RenderLost => (flags & MirrorProtocol.FlagRenderLost) != 0;
        public bool CameraUnderwater => (waterFlags & MirrorProtocol.WaterCameraUnder) != 0;
        public uint oceanMode, oceanSeed, oceanFlags; public float oceanScale; public double oceanWaveTime;   // v1.6 modern ocean (zero from older writers)
        public bool OceanModern => minorVersion >= 6 && oceanMode == 1 && (oceanFlags & 1) != 0;
        public bool LocalSwimming => (waterFlags & MirrorProtocol.WaterLocalSwimming) != 0;
        /// <summary>Round 2 bit6: the client draws this frame (Unity's window is hidden meanwhile).</summary>
        public bool ClientScene => (flags & MirrorProtocol.FlagClientScene) != 0;
        /// <summary>2026-10-31 bit7: the eye is in the character creator page.</summary>
        public bool CreatorScene => (flags & MirrorProtocol.FlagCreatorScene) != 0;

        public bool InWorld => (flags & MirrorProtocol.FlagInWorld) != 0;
        public bool FirstPerson => (flags & MirrorProtocol.FlagFirstPerson) != 0;
        public bool ShuttingDown => (flags & MirrorProtocol.FlagShuttingDown) != 0;

        public static MirrorHeader Decode(byte[] b)
        {
            var h = new MirrorHeader();
            h.seq = BitConverter.ToUInt64(b, MirrorProtocol.O_Seq);
            h.frameIndex = BitConverter.ToUInt64(b, MirrorProtocol.O_FrameIndex);
            h.gameTime = BitConverter.ToDouble(b, MirrorProtocol.O_GameTime);
            h.hostHwnd = BitConverter.ToUInt64(b, MirrorProtocol.O_HostHwnd);
            h.viewW = BitConverter.ToUInt32(b, MirrorProtocol.O_ViewW);
            h.viewH = BitConverter.ToUInt32(b, MirrorProtocol.O_ViewH);
            h.flags = BitConverter.ToUInt32(b, MirrorProtocol.O_Flags);
            h.camX = BitConverter.ToDouble(b, 64); h.camY = BitConverter.ToDouble(b, 72); h.camZ = BitConverter.ToDouble(b, 80);
            h.qx = F(b, 88); h.qy = F(b, 92); h.qz = F(b, 96); h.qw = F(b, 100);
            h.fov = F(b, 104); h.near = F(b, 108); h.far = F(b, 112); h.timeOfDay = F(b, 116);
            h.sunDirX = F(b, 120); h.sunDirY = F(b, 124); h.sunDirZ = F(b, 128);
            h.sunR = F(b, 132); h.sunG = F(b, 136); h.sunB = F(b, 140);
            h.ambR = F(b, 144); h.ambG = F(b, 148); h.ambB = F(b, 152);
            h.fogR = F(b, 156); h.fogG = F(b, 160); h.fogB = F(b, 164);
            h.fogStart = F(b, 168); h.fogEnd = F(b, 172);
            h.rain = F(b, 176); h.snow = F(b, 180); h.storm = F(b, 184); h.cloud = F(b, 188);
            h.playerX = BitConverter.ToDouble(b, 192); h.playerY = BitConverter.ToDouble(b, 200); h.playerZ = BitConverter.ToDouble(b, 208);
            h.actorCount = BitConverter.ToUInt32(b, 216); h.actorTableOffset = BitConverter.ToUInt32(b, 220);
            h.boneDataOffset = BitConverter.ToUInt32(b, 224); h.boneDataBytesUsed = BitConverter.ToUInt32(b, 228);
            h.eventCount = BitConverter.ToUInt32(b, 232); h.eventTableOffset = BitConverter.ToUInt32(b, 236);
            h.partCount = BitConverter.ToUInt32(b, 240); h.partTableOffset = BitConverter.ToUInt32(b, 244);
            h.partBytes = BitConverter.ToUInt32(b, 248); h.minorVersion = BitConverter.ToUInt32(b, 252);
            if (h.minorVersion >= 5)
            {
                h.slotIndex = U(b, MirrorProtocol.O_SlotIndex); h.slotCount = U(b, MirrorProtocol.O_SlotCount); h.slotBytes = U(b, MirrorProtocol.O_SlotBytes); h.mappingBytes = U(b, MirrorProtocol.O_MappingBytes);
                h.actorExtraOffset = U(b, MirrorProtocol.O_ActorExtraOffset); h.actorExtraBytes = U(b, MirrorProtocol.O_ActorExtraBytes);
                h.partExtraOffset = U(b, MirrorProtocol.O_PartExtraOffset); h.partExtraBytes = U(b, MirrorProtocol.O_PartExtraBytes);
                h.slotSeq = BitConverter.ToUInt64(b, MirrorProtocol.O_SlotSeq); h.waterSurfaceY = F(b, MirrorProtocol.O_WaterSurfaceY); h.waterFlags = U(b, MirrorProtocol.O_WaterFlags);
                h.localCharacterId = BitConverter.ToUInt64(b, MirrorProtocol.O_LocalCharacterId); h.localMountId = BitConverter.ToUInt64(b, MirrorProtocol.O_LocalMountId);
                h.windowWidth = U(b, MirrorProtocol.O_WindowWidth); h.windowHeight = U(b, MirrorProtocol.O_WindowHeight); h.uiGeneration = U(b, MirrorProtocol.O_UiGeneration);
                h.uiTextureCount = U(b, MirrorProtocol.O_UiTextureCount); h.publishHz = U(b, MirrorProtocol.O_PublishHz); h.writerProcessId = U(b, MirrorProtocol.O_WriterProcessId);
                h.droppedActors = U(b, MirrorProtocol.O_DroppedActors); h.droppedParts = U(b, MirrorProtocol.O_DroppedParts);
            }
            if (h.minorVersion >= 6) { h.oceanMode = U(b, MirrorProtocol.O_OceanMode); h.oceanSeed = U(b, MirrorProtocol.O_OceanSeed); h.oceanScale = F(b, MirrorProtocol.O_OceanScale); h.oceanFlags = U(b, MirrorProtocol.O_OceanFlags); h.oceanWaveTime = BitConverter.ToDouble(b, MirrorProtocol.O_OceanWaveTime); }
            if (h.minorVersion >= 4) { h.cameraLayerNear = F(b, MirrorProtocol.O_CameraLayerNear); h.cameraLayerActors = BitConverter.ToUInt32(b, MirrorProtocol.O_CameraLayerActors); h.viewFlags = BitConverter.ToUInt32(b, MirrorProtocol.O_ViewFlags); }
            return h;
        }
        static float F(byte[] b, int o) => BitConverter.ToSingle(b, o);
        static uint U(byte[] b, int o) => BitConverter.ToUInt32(b, o);
    }

    /// <summary>One decoded actor entry.</summary>
    public struct MirrorActorState
    {
        public ulong id;
        public ActorKind kind;
        public uint flags;
        public double x, y, z;
        public float qx, qy, qz, qw, sx, sy, sz;
        public uint boneCount, boneOffset, reserved;
        public string modelName;
        /// <summary>v1.5: spawn counter for reused ids (0 from older writers): a change means a new object with the same id.</summary>
        public uint spawnCounter;

        /// <summary>Native extension (offset 76 bit0): drawn in the first-person camera layer (hands / FP body).</summary>
        public bool FirstPersonLayer => (reserved & 1) != 0;
        /// <summary>v1.1 (offset 76 bit1): an unskinned attachment drawn through its parent's parts - not an actor of its own.</summary>
        public bool PartOfParent => (reserved & MirrorProtocol.ActorPartOfParent) != 0;
        /// <summary>modelName without folder and extension, e.g. xml/animations/hum_m.xml -> hum_m.</summary>
        public string ModelBaseName => System.IO.Path.GetFileNameWithoutExtension(modelName ?? "");

        public bool Visible => (flags & MirrorProtocol.ActorVisible) != 0;
        public bool Skinned => (flags & MirrorProtocol.ActorSkinned) != 0;
        public bool Dead => (flags & MirrorProtocol.ActorDead) != 0 || (extraFlags & MirrorProtocol.ActorExtraDead) != 0;
        /// <summary>v1.5 actor extras present (spawnCounter / extraFlags / waterState / attachParentId valid).</summary>
        public bool hasExtras;
        public uint extraFlags; public int waterState; public ulong attachParentId;
        public bool CastsShadow => !hasExtras || (extraFlags & MirrorProtocol.ActorExtraShadow) != 0;
        public bool Swimming => (extraFlags & MirrorProtocol.ActorExtraSwimming) != 0;
        /// <summary>Round 2 actor extras +20: 0 unknown (no Java bridge), 1 alive, 2 downed, 3 / 4 dead.</summary>
        public uint lifeState;
        public bool Downed => lifeState == MirrorProtocol.LifeDowned || (extraFlags & MirrorProtocol.ActorExtraDowned) != 0;

        /// <summary>v1.5: fill the extras from the actor-extras record at o (ignored when its actorId does not match).</summary>
        public void DecodeExtras(byte[] b, int o)
        {
            if (BitConverter.ToUInt64(b, o) != id) return;
            hasExtras = true;
            spawnCounter = BitConverter.ToUInt32(b, o + 8); extraFlags = BitConverter.ToUInt32(b, o + 12);
            waterState = BitConverter.ToInt32(b, o + 16); attachParentId = BitConverter.ToUInt64(b, o + 24);
            lifeState = BitConverter.ToUInt32(b, o + MirrorProtocol.AX_LifeState);
        }

        public static MirrorActorState Decode(byte[] b, int o)
        {
            var a = new MirrorActorState();
            a.id = BitConverter.ToUInt64(b, o + MirrorProtocol.A_Id);
            a.kind = (ActorKind)BitConverter.ToUInt32(b, o + MirrorProtocol.A_Kind);
            a.flags = BitConverter.ToUInt32(b, o + MirrorProtocol.A_Flags);
            a.x = BitConverter.ToDouble(b, o + 16); a.y = BitConverter.ToDouble(b, o + 24); a.z = BitConverter.ToDouble(b, o + 32);
            a.qx = BitConverter.ToSingle(b, o + 40); a.qy = BitConverter.ToSingle(b, o + 44); a.qz = BitConverter.ToSingle(b, o + 48); a.qw = BitConverter.ToSingle(b, o + 52);
            a.sx = BitConverter.ToSingle(b, o + 56); a.sy = BitConverter.ToSingle(b, o + 60); a.sz = BitConverter.ToSingle(b, o + 64);
            a.boneCount = BitConverter.ToUInt32(b, o + MirrorProtocol.A_BoneCount);
            a.boneOffset = BitConverter.ToUInt32(b, o + MirrorProtocol.A_BoneOffset);
            a.reserved = BitConverter.ToUInt32(b, o + 76);
            a.modelName = MirrorProtocol.ReadName(b, o + MirrorProtocol.A_Name);
            return a;
        }
    }

    /// <summary>v1.1: one mesh part an actor is drawn with (see MIRROR_PROTOCOL.md "## v1.1 parts").</summary>
    public struct MirrorPartState
    {
        public ulong actorId, sourceObjectId;
        public uint actorIndex, flags, partIndex, materialCount;
        public int attachBone;
        public float px, py, pz, qx, qy, qz, qw, sx, sy, sz;
        public string meshName, shaderName;
        public int textureCount;
        public uint tex0Mat, tex1Mat, tex2Mat, tex3Mat;
        public string tex0, tex1, tex2, tex3;

        public bool Visible => (flags & MirrorProtocol.PartVisible) != 0;
        public bool Skinned => (flags & MirrorProtocol.PartSkinned) != 0;
        public bool AttachedObject => (flags & MirrorProtocol.PartAttachedObject) != 0;
        /// <summary>v1.5 part extras: index + 1 of this part's record in MirrorReader's part-extras buffer (0 = none), its flags and
        /// the object diffuse (rgba; alpha &lt; 1 = fade / invisibility). Per-material colours: MirrorReader.TryGetPartMaterialDiffuse.</summary>
        public int extraSlot;   // index + 1 (0 = no extras, also for hand-made states)
        /// <summary>v1.7: index + 1 of this part in the frame's part table (= its material shader row; 0 = hand-made state).</summary>
        public int tableSlot;
        public int ExtraIndex => extraSlot - 1;
        public uint extraFlags, materialStateCount;
        public float odR, odG, odB, odA;
        /// <summary>v1.5 objectAmbient (REPGlobalMaterialAmbient): the sfx shaders read it as runtime values (uv scroll start/end/
        /// times, explosion life), see MeshSfx.shader _AmbMode.</summary>
        public float oaR, oaG, oaB, oaA;
        public bool HasExtras => extraSlot > 0;
        public bool CastsShadow => extraSlot <= 0 || (extraFlags & MirrorProtocol.PartExtraShadow) != 0;

        public void DecodeExtras(byte[] b, int o, int index)
        {
            extraSlot = index + 1;
            extraFlags = BitConverter.ToUInt32(b, o); materialStateCount = Math.Min(BitConverter.ToUInt32(b, o + 4), (uint)MirrorProtocol.PartExtraMaterials);
            oaR = BitConverter.ToSingle(b, o + 8); oaG = BitConverter.ToSingle(b, o + 12); oaB = BitConverter.ToSingle(b, o + 16); oaA = BitConverter.ToSingle(b, o + 20);
            odR = BitConverter.ToSingle(b, o + 24); odG = BitConverter.ToSingle(b, o + 28); odB = BitConverter.ToSingle(b, o + 32); odA = BitConverter.ToSingle(b, o + 36);
        }
        /// <summary>Stable key of the part within its owner: attached object id + part index (own parts: id 0).</summary>
        public ulong Key => (sourceObjectId << 8) ^ partIndex;
        /// <summary>meshName without folder, lower case (the parts library key), e.g. mesh/sfa/hum_m_torso02.sfam -> hum_m_torso02.sfam.</summary>
        public string MeshKey => KeyOf(meshName);
        public static string KeyOf(string name)
        {
            if (string.IsNullOrEmpty(name)) return "";
            lock (keys)
            {
                if (keys.TryGetValue(name, out var k)) return k;   // cached: no Substring / ToLower per part per frame
                int s = Math.Max(name.LastIndexOf('/'), name.LastIndexOf('\\'));
                k = (s >= 0 ? name.Substring(s + 1) : name).ToLowerInvariant();
                if (keys.Count > 65536) keys.Clear();
                keys[name] = k; return k;
            }
        }
        static readonly System.Collections.Generic.Dictionary<string, string> keys = new System.Collections.Generic.Dictionary<string, string>();

        public bool TryGetTexture(uint material, out string name)
        {
            name = null;
            if (textureCount > 0 && tex0Mat == material) name = tex0;
            if (textureCount > 1 && tex1Mat == material) name = tex1;
            if (textureCount > 2 && tex2Mat == material) name = tex2;
            if (textureCount > 3 && tex3Mat == material) name = tex3;
            return !string.IsNullOrEmpty(name);
        }

        public static MirrorPartState Decode(byte[] b, int o)
        {
            var p = new MirrorPartState();
            p.actorId = BitConverter.ToUInt64(b, o + MirrorProtocol.P_ActorId);
            p.sourceObjectId = BitConverter.ToUInt64(b, o + MirrorProtocol.P_SourceId);
            p.actorIndex = BitConverter.ToUInt32(b, o + MirrorProtocol.P_ActorIndex);
            p.flags = BitConverter.ToUInt32(b, o + MirrorProtocol.P_Flags);
            p.attachBone = BitConverter.ToInt32(b, o + MirrorProtocol.P_Bone);
            p.partIndex = BitConverter.ToUInt32(b, o + MirrorProtocol.P_PartIndex);
            p.px = BitConverter.ToSingle(b, o + 32); p.py = BitConverter.ToSingle(b, o + 36); p.pz = BitConverter.ToSingle(b, o + 40);
            p.qx = BitConverter.ToSingle(b, o + 44); p.qy = BitConverter.ToSingle(b, o + 48); p.qz = BitConverter.ToSingle(b, o + 52); p.qw = BitConverter.ToSingle(b, o + 56);
            p.sx = BitConverter.ToSingle(b, o + 60); p.sy = BitConverter.ToSingle(b, o + 64); p.sz = BitConverter.ToSingle(b, o + 68);
            p.textureCount = (int)Math.Min(BitConverter.ToUInt32(b, o + MirrorProtocol.P_TextureCount), (uint)MirrorProtocol.MaxPartTextures);
            p.materialCount = BitConverter.ToUInt32(b, o + MirrorProtocol.P_MaterialCount);
            p.meshName = MirrorProtocol.ReadName(b, o + MirrorProtocol.P_Mesh, MirrorProtocol.ModelNameBytes);
            p.shaderName = MirrorProtocol.ReadName(b, o + MirrorProtocol.P_Shader, MirrorProtocol.ShaderNameBytes);
            for (int i = 0; i < p.textureCount; i++)
            {
                int t = o + MirrorProtocol.P_Textures + i * MirrorProtocol.PartTextureBytes;
                uint m = BitConverter.ToUInt32(b, t); string n = MirrorProtocol.ReadName(b, t + 4, MirrorProtocol.PartTextureNameBytes);
                switch (i) { case 0: p.tex0Mat = m; p.tex0 = n; break; case 1: p.tex1Mat = m; p.tex1 = n; break; case 2: p.tex2Mat = m; p.tex2 = n; break; default: p.tex3Mat = m; p.tex3 = n; break; }
            }
            return p;
        }

        /// <summary>Writer side (fake writer / tests): encode at offset o (512 bytes).</summary>
        public void Encode(byte[] b, int o)
        {
            Array.Clear(b, o, MirrorProtocol.PartBytes);
            void U32(int k, uint v) => BitConverter.TryWriteBytes(new Span<byte>(b, o + k, 4), v);
            void F(int k, float v) => BitConverter.TryWriteBytes(new Span<byte>(b, o + k, 4), v);
            BitConverter.TryWriteBytes(new Span<byte>(b, o, 8), actorId); BitConverter.TryWriteBytes(new Span<byte>(b, o + 8, 8), sourceObjectId);
            U32(16, actorIndex); U32(20, flags); BitConverter.TryWriteBytes(new Span<byte>(b, o + 24, 4), attachBone); U32(28, partIndex);
            F(32, px); F(36, py); F(40, pz); F(44, qx); F(48, qy); F(52, qz); F(56, qw); F(60, sx); F(64, sy); F(68, sz);
            U32(72, (uint)textureCount); U32(76, materialCount);
            MirrorProtocol.WriteName(b, o + MirrorProtocol.P_Mesh, meshName, MirrorProtocol.ModelNameBytes);
            MirrorProtocol.WriteName(b, o + MirrorProtocol.P_Shader, shaderName, MirrorProtocol.ShaderNameBytes);
            for (int i = 0; i < textureCount && i < MirrorProtocol.MaxPartTextures; i++)
            {
                int t = o + MirrorProtocol.P_Textures + i * MirrorProtocol.PartTextureBytes;
                uint m = i == 0 ? tex0Mat : i == 1 ? tex1Mat : i == 2 ? tex2Mat : tex3Mat; string n = i == 0 ? tex0 : i == 1 ? tex1 : i == 2 ? tex2 : tex3;
                BitConverter.TryWriteBytes(new Span<byte>(b, t, 4), m); MirrorProtocol.WriteName(b, t + 4, n, MirrorProtocol.PartTextureNameBytes);
            }
        }

        public void AddTexture(uint material, string name)
        {
            switch (textureCount)
            {
                case 0: tex0Mat = material; tex0 = name; break;
                case 1: tex1Mat = material; tex1 = name; break;
                case 2: tex2Mat = material; tex2 = name; break;
                case 3: tex3Mat = material; tex3 = name; break;
                default: return;
            }
            textureCount++;
        }
    }

    /// <summary>Round 2 sky planets table entry (80 bytes; MIRROR_PROTOCOL.md "Sky planets table"). Directions are world
    /// directions (same axes as Unity, the mirror only translates).</summary>
    public struct MirrorPlanet
    {
        public float dirX, dirY, dirZ, angularRadius, selfX, selfY, selfZ, glare;
        public float colR, colG, colB, colA, lightR, lightG, lightB, intensity;
        public uint flags, kind;
        public bool Visible => (flags & MirrorProtocol.PlanetVisible) != 0;
        public bool Active => (flags & MirrorProtocol.PlanetActive) != 0;
        public bool IsSun => (flags & MirrorProtocol.PlanetSun) != 0 || kind == MirrorProtocol.PlanetKindSun;
        public bool Valid => !float.IsNaN(dirX + dirY + dirZ) && !float.IsInfinity(dirX + dirY + dirZ) && (dirX * dirX + dirY * dirY + dirZ * dirZ) > 0.25f;

        public static MirrorPlanet Decode(byte[] b, int o)
        {
            float F(int k) => BitConverter.ToSingle(b, o + k);
            return new MirrorPlanet { dirX = F(0), dirY = F(4), dirZ = F(8), angularRadius = F(12), selfX = F(16), selfY = F(20), selfZ = F(24), glare = F(28),
                colR = F(32), colG = F(36), colB = F(40), colA = F(44), lightR = F(48), lightG = F(52), lightB = F(56), intensity = F(60),
                flags = BitConverter.ToUInt32(b, o + 64), kind = BitConverter.ToUInt32(b, o + 68) };
        }

        /// <summary>Writer side (fake writer / tests).</summary>
        public void Encode(byte[] b, int o)
        {
            Array.Clear(b, o, MirrorProtocol.PlanetEntryBytes);
            void F(int k, float v) => BitConverter.TryWriteBytes(new Span<byte>(b, o + k, 4), v);
            F(0, dirX); F(4, dirY); F(8, dirZ); F(12, angularRadius); F(16, selfX); F(20, selfY); F(24, selfZ); F(28, glare);
            F(32, colR); F(36, colG); F(40, colB); F(44, colA); F(48, lightR); F(52, lightG); F(56, lightB); F(60, intensity);
            BitConverter.TryWriteBytes(new Span<byte>(b, o + 64, 4), flags); BitConverter.TryWriteBytes(new Span<byte>(b, o + 68, 4), kind);
        }
    }
}

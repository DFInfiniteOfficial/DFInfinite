// Win32 named file mapping for the DF64 mirror (pure .NET, no UnityEngine): open read-only (reader) or create (fake writer),
// and seqlock-checked snapshot copies. P/Invoke is used instead of System.IO.MemoryMappedFiles because Mono's named-mapping
// support on Windows is version dependent; this is the same CreateFileMappingW/OpenFileMappingW the native client uses.
using System;
using System.Runtime.InteropServices;
using System.Threading;

namespace DFMirror
{
    public sealed class MirrorSharedMemory : IDisposable
    {
        const uint FILE_MAP_READ = 0x0004, FILE_MAP_WRITE = 0x0002, PAGE_READWRITE = 0x04;
        static readonly IntPtr INVALID_HANDLE_VALUE = new IntPtr(-1);

        [DllImport("kernel32.dll", SetLastError = true, CharSet = CharSet.Unicode)]
        static extern IntPtr OpenFileMappingW(uint access, bool inherit, string name);
        [DllImport("kernel32.dll", SetLastError = true, CharSet = CharSet.Unicode)]
        static extern IntPtr CreateFileMappingW(IntPtr file, IntPtr attrs, uint protect, uint sizeHigh, uint sizeLow, string name);
        [DllImport("kernel32.dll", SetLastError = true)]
        static extern IntPtr MapViewOfFile(IntPtr map, uint access, uint offHigh, uint offLow, UIntPtr bytes);
        [DllImport("kernel32.dll", SetLastError = true)]
        static extern bool UnmapViewOfFile(IntPtr view);
        [DllImport("kernel32.dll", SetLastError = true)]
        static extern bool CloseHandle(IntPtr h);

        IntPtr handle, view;
        /// <summary>Actual size of the mapped view (VirtualQuery): 16 MiB for a v1.4 writer, 32 MiB for a 2-slot v1.5 writer.</summary>
        public readonly long viewBytes;
        [StructLayout(LayoutKind.Sequential)] struct MEMORY_BASIC_INFORMATION { public IntPtr BaseAddress, AllocationBase; public uint AllocationProtect; public IntPtr RegionSize; public uint State, Protect, Type; }
        [DllImport("kernel32.dll")] static extern UIntPtr VirtualQuery(IntPtr address, out MEMORY_BASIC_INFORMATION info, UIntPtr length);
        public readonly bool writable;
        public readonly int size;
        public IntPtr View => view;
        public bool IsOpen => view != IntPtr.Zero;

        MirrorSharedMemory(IntPtr h, IntPtr v, bool w, int s)
        {
            handle = h; view = v; writable = w; size = s;
            try { if (VirtualQuery(v, out var mbi, (UIntPtr)Marshal.SizeOf<MEMORY_BASIC_INFORMATION>()) != UIntPtr.Zero) viewBytes = mbi.RegionSize.ToInt64(); } catch (Exception) { }
            if (viewBytes <= 0) viewBytes = s;
        }

        /// <summary>Open an existing mapping read-only; null if it does not exist (yet).</summary>
        public static MirrorSharedMemory TryOpen(string name = MirrorProtocol.MappingName, int size = MirrorProtocol.TotalBytes)
        {
            var h = OpenFileMappingW(FILE_MAP_READ, false, name);
            if (h == IntPtr.Zero) return null;
            var v = MapViewOfFile(h, FILE_MAP_READ, 0, 0, UIntPtr.Zero); // whole mapping
            if (v == IntPtr.Zero) { CloseHandle(h); return null; }
            return new MirrorSharedMemory(h, v, false, size);
        }

        /// <summary>Create (or open) the mapping writable - used by the fake writer only.</summary>
        public static MirrorSharedMemory Create(string name = MirrorProtocol.MappingName, int size = MirrorProtocol.TotalBytes)
        {
            var h = CreateFileMappingW(INVALID_HANDLE_VALUE, IntPtr.Zero, PAGE_READWRITE, 0, (uint)size, name);
            if (h == IntPtr.Zero) throw new InvalidOperationException("CreateFileMappingW failed, error " + Marshal.GetLastWin32Error());
            var v = MapViewOfFile(h, FILE_MAP_READ | FILE_MAP_WRITE, 0, 0, (UIntPtr)(uint)size);
            if (v == IntPtr.Zero) { CloseHandle(h); throw new InvalidOperationException("MapViewOfFile failed, error " + Marshal.GetLastWin32Error()); }
            return new MirrorSharedMemory(h, v, true, size);
        }

        public long ReadSeq() { long s = Marshal.ReadInt64(view, MirrorProtocol.O_Seq); Thread.MemoryBarrier(); return s; }

        /// <summary>
        /// Seqlock snapshot: copies the header, the actor table and the used bone data into the given buffers.
        /// Returns false (buffers undefined) if the writer was mid-frame or the block is not a valid v1 block.
        /// </summary>
        public bool TrySnapshot(byte[] header, ref byte[] actors, ref byte[] bones, out int actorBytes, out int boneBytes)
        {
            byte[] none = null;
            return TrySnapshot(header, ref actors, ref bones, ref none, out actorBytes, out boneBytes, out _);
        }

        /// <summary>As above, plus the v1.1 parts table (partBytes = 0 for a v1.0 block; the buffer grows on demand).</summary>
        public bool TrySnapshot(byte[] header, ref byte[] actors, ref byte[] bones, ref byte[] parts, out int actorBytes, out int boneBytes, out int partBytes)
        {
            byte[] none = null;
            return TrySnapshot(header, ref actors, ref bones, ref parts, ref none, out actorBytes, out boneBytes, out partBytes, out _);
        }

        /// <summary>As above, plus the v1.3 effects block (effectBytes = 0 when the frame has none; null buffer = skip it).</summary>
        public bool TrySnapshot(byte[] header, ref byte[] actors, ref byte[] bones, ref byte[] parts, ref byte[] effects, out int actorBytes, out int boneBytes, out int partBytes, out int effectBytes)
            => TrySnapshot(header, ref actors, ref bones, ref parts, ref effects, ulong.MaxValue, out _, out actorBytes, out boneBytes, out partBytes, out effectBytes);

        /// <summary>The frameIndex field (an aligned 8-byte read, atomic on x64; no seqlock - only used to see whether a new frame
        /// was published).</summary>
        /// <summary>Round 2 sky planets table of the last accepted v1.5 table snapshot (MirrorProtocol.PlanetEntryBytes each). Kept
        /// across header-only frames; PlanetCount 0 = the writer sends no table (pre-round-2 client).</summary>
        public readonly byte[] Planets = new byte[MirrorProtocol.MaxPlanets * MirrorProtocol.PlanetEntryBytes];
        public int PlanetCount { get; private set; }
        readonly byte[] planetScratch = new byte[MirrorProtocol.MaxPlanets * MirrorProtocol.PlanetEntryBytes];
        /// <summary>v1.7 material shader table of the last accepted table frame: names (count x 64 bytes) and rows (one per part,
        /// MaterialShaderRowBytes each). Counts 0 = the writer sends no table. Double buffered: a torn copy never touches these.</summary>
        public byte[] MaterialShaderNames { get; private set; } = new byte[MirrorProtocol.MaxMaterialShaderNames * MirrorProtocol.MaterialShaderNameBytes];
        public byte[] MaterialShaderRows { get; private set; } = new byte[64 * MirrorProtocol.MaterialShaderRowBytes];
        public int MaterialShaderNameCount { get; private set; }
        public int MaterialShaderRowCount { get; private set; }
        byte[] msNameScratch = new byte[MirrorProtocol.MaxMaterialShaderNames * MirrorProtocol.MaterialShaderNameBytes], msRowScratch = new byte[64 * MirrorProtocol.MaterialShaderRowBytes];

        public ulong PeekFrameIndex() => (ulong)Marshal.ReadInt64(view, MirrorProtocol.O_FrameIndex);

        /// <summary>As above; when the header's frameIndex equals skipTablesFor, or the header says "not in world" (load screen /
        /// shutdown: the tables are stale), only the header is copied (tables = false). 2026-10-26 WAVE-B: the tables (up to
        /// ~5 MB) were copied every Unity frame and then thrown away when the frame was not new.</summary>
        public bool TrySnapshot(byte[] header, ref byte[] actors, ref byte[] bones, ref byte[] parts, ref byte[] effects, ulong skipTablesFor, out bool tables,
            out int actorBytes, out int boneBytes, out int partBytes, out int effectBytes)
        {
            byte[] ax = null, px = null;
            return TrySnapshot(header, ref actors, ref bones, ref parts, ref effects, ref ax, ref px, skipTablesFor, out tables, out actorBytes, out boneBytes, out partBytes, out effectBytes, out _, out _);
        }

        /// <summary>Full snapshot, v1.0 .. v1.5. v1.5 (minorVersion >= 5, slotCount >= 1): the main seqlock covers only the
        /// header; the tables live in slot slotIndex at ABSOLUTE offsets and are validated with that slot's slotSeq on the
        /// control page (equal to the header's slotSeq before and after the copy). v1.4 and older: one seqlock around everything.
        /// actorExtras / partExtras (v1.5) receive the extras tables parallel to the actor / part tables.</summary>
        public bool TrySnapshot(byte[] header, ref byte[] actors, ref byte[] bones, ref byte[] parts, ref byte[] effects, ref byte[] actorExtras, ref byte[] partExtras,
            ulong skipTablesFor, out bool tables, out int actorBytes, out int boneBytes, out int partBytes, out int effectBytes, out int actorExtraBytes, out int partExtraBytes)
        {
            actorBytes = boneBytes = partBytes = effectBytes = actorExtraBytes = partExtraBytes = 0; tables = false;
            long s1 = ReadSeq();
            if ((s1 & 1) != 0) return false;
            Marshal.Copy(view, header, 0, MirrorProtocol.HeaderBytes);
            Thread.MemoryBarrier();
            if (BitConverter.ToUInt32(header, 0) != MirrorProtocol.Magic || BitConverter.ToUInt32(header, 4) != MirrorProtocol.Version) return false;
            uint minor = BitConverter.ToUInt32(header, MirrorProtocol.O_MinorVersion);
            bool v15 = minor >= 5 && BitConverter.ToUInt32(header, MirrorProtocol.O_SlotCount) >= 1;
            if (v15 || BitConverter.ToUInt64(header, MirrorProtocol.O_FrameIndex) == skipTablesFor || (BitConverter.ToUInt32(header, MirrorProtocol.O_Flags) & MirrorProtocol.FlagInWorld) == 0)
            {
                // the header itself must be consistent (v1.5: the seqlock covers only the header)
                if (Marshal.ReadInt64(view, MirrorProtocol.O_Seq) != s1) return false;
                if (BitConverter.ToUInt64(header, MirrorProtocol.O_FrameIndex) == skipTablesFor || (BitConverter.ToUInt32(header, MirrorProtocol.O_Flags) & MirrorProtocol.FlagInWorld) == 0) return true;
            }
            long limit = viewBytes > 0 ? viewBytes : size;   // the real view (16 or 32 MiB)
            int slotSeqAt = 0; long slotSeq = 0;
            if (v15)
            {
                uint k = BitConverter.ToUInt32(header, MirrorProtocol.O_SlotIndex);
                if (k >= MirrorProtocol.MaxSlots) return false;
                uint mapping = BitConverter.ToUInt32(header, MirrorProtocol.O_MappingBytes);
                if (mapping > 0) limit = Math.Min(limit, mapping);
                slotSeqAt = MirrorProtocol.CP_SlotSeq0 + (int)k * MirrorProtocol.CP_SlotSeqStride;
                slotSeq = BitConverter.ToInt64(header, MirrorProtocol.O_SlotSeq);
                if ((slotSeq & 1) != 0 || Marshal.ReadInt64(view, slotSeqAt) != slotSeq) return false;   // slot being rewritten: retry
                Thread.MemoryBarrier();
            }
            uint count = BitConverter.ToUInt32(header, MirrorProtocol.O_ActorCount);
            uint aOff = BitConverter.ToUInt32(header, MirrorProtocol.O_ActorTableOffset);
            uint bOff = BitConverter.ToUInt32(header, MirrorProtocol.O_BoneDataOffset);
            uint bUsed = BitConverter.ToUInt32(header, MirrorProtocol.O_BoneDataBytesUsed);
            long aLen = (long)count * MirrorProtocol.ActorBytes;
            if (count > 0 && (aOff < MirrorProtocol.HeaderBytes || aOff + aLen > limit)) return false;
            if (bUsed > 0 && (bOff < MirrorProtocol.HeaderBytes || (long)bOff + bUsed > limit)) return false;
            uint pCount = BitConverter.ToUInt32(header, MirrorProtocol.O_PartCount), pOff = BitConverter.ToUInt32(header, MirrorProtocol.O_PartTableOffset);
            long pLen = (long)pCount * MirrorProtocol.PartBytes;
            if (pCount > 0 && (BitConverter.ToUInt32(header, MirrorProtocol.O_PartBytes) != MirrorProtocol.PartBytes || pOff < MirrorProtocol.HeaderBytes || pOff + pLen > limit)) return false;
            if (aLen > 0)
            {
                if (actors == null || actors.Length < aLen) actors = new byte[Math.Max(aLen, 64 * MirrorProtocol.ActorBytes)];
                Marshal.Copy(view + (int)aOff, actors, 0, (int)aLen);
            }
            if (bUsed > 0)
            {
                if (bones == null || bones.Length < bUsed) bones = new byte[Math.Max(bUsed, 64 * 1024)];
                Marshal.Copy(view + (int)bOff, bones, 0, (int)bUsed);
            }
            if (pLen > 0)
            {
                if (parts == null || parts.Length < pLen) parts = new byte[Math.Max(pLen, 64 * MirrorProtocol.PartBytes)];
                Marshal.Copy(view + (int)pOff, parts, 0, (int)pLen);
            }
            uint fBytes = BitConverter.ToUInt32(header, MirrorProtocol.O_EventCount), fOff = BitConverter.ToUInt32(header, MirrorProtocol.O_EventTableOffset);
            bool fx = effects != null && minor >= 3 && fBytes >= MirrorProtocol.EffectsHeaderBytes && fOff >= MirrorProtocol.HeaderBytes;
            if (fx)
            {
                if ((long)fOff + fBytes > limit || fBytes > MirrorProtocol.EffectsMaxBytes) return false;
                if (effects.Length < fBytes) effects = new byte[Math.Max(fBytes, 64 * 1024)];
                Marshal.Copy(view + (int)fOff, effects, 0, (int)fBytes);
            }
            long axLen = 0, pxLen = 0; int planets = 0, msNames = 0, msRows = 0;
            // round 2: sky planets table inside the slot (covered by slotSeq); HDRP pass 4: a single-block writer (the offline fake
            // writer, minor >= 5 with slotCount 0, covered by the main seqlock) may send one too
            bool planetsOk = v15 || minor >= 5;
            if (planetsOk)
            {
                uint plN = BitConverter.ToUInt32(header, MirrorProtocol.O_PlanetCount), plOff = BitConverter.ToUInt32(header, MirrorProtocol.O_PlanetTableOffset);
                if (plN > 0 && plOff >= MirrorProtocol.HeaderBytes && BitConverter.ToUInt32(header, MirrorProtocol.O_PlanetEntryBytes) == MirrorProtocol.PlanetEntryBytes)
                {
                    planets = (int)Math.Min(plN, (uint)MirrorProtocol.MaxPlanets);
                    if ((long)plOff + planets * MirrorProtocol.PlanetEntryBytes > limit) planets = 0;
                    else Marshal.Copy(view + (int)plOff, planetScratch, 0, planets * MirrorProtocol.PlanetEntryBytes);
                }
            }
            if (v15)
            {
                // v1.7 material shader table (inside the slot, covered by slotSeq); a malformed table is ignored, never the frame
                uint msOff = BitConverter.ToUInt32(header, MirrorProtocol.O_MaterialShaderOffset);
                int msN = BitConverter.ToUInt16(header, MirrorProtocol.O_MaterialShaderNameCount), msSlots = BitConverter.ToUInt16(header, MirrorProtocol.O_MaterialShaderSlots);
                if (minor >= 7 && msOff >= MirrorProtocol.HeaderBytes && pCount > 0 && msSlots == MirrorProtocol.MaterialShaderSlots && msN <= MirrorProtocol.MaxMaterialShaderNames
                    && (long)msOff + MirrorProtocol.MaterialShaderRowsOffset + (long)pCount * MirrorProtocol.MaterialShaderRowBytes <= limit)
                {
                    msNames = msN; msRows = (int)pCount;
                    if (msN > 0) Marshal.Copy(view + (int)msOff, msNameScratch, 0, msN * MirrorProtocol.MaterialShaderNameBytes);
                    int rowBytes = msRows * MirrorProtocol.MaterialShaderRowBytes;
                    if (msRowScratch.Length < rowBytes) msRowScratch = new byte[Math.Max(rowBytes, msRowScratch.Length * 2)];
                    Marshal.Copy(view + (int)msOff + MirrorProtocol.MaterialShaderRowsOffset, msRowScratch, 0, rowBytes);
                }
                uint axOff = BitConverter.ToUInt32(header, MirrorProtocol.O_ActorExtraOffset), pxOff = BitConverter.ToUInt32(header, MirrorProtocol.O_PartExtraOffset);
                if (actorExtras != null || axOff == 0) { }
                if (axOff != 0 && BitConverter.ToUInt32(header, MirrorProtocol.O_ActorExtraBytes) == MirrorProtocol.ActorExtraBytes && count > 0)
                {
                    axLen = (long)count * MirrorProtocol.ActorExtraBytes;
                    if (axOff < MirrorProtocol.HeaderBytes || axOff + axLen > limit) return false;
                    if (actorExtras == null || actorExtras.Length < axLen) actorExtras = new byte[Math.Max(axLen, 64 * MirrorProtocol.ActorExtraBytes)];
                    Marshal.Copy(view + (int)axOff, actorExtras, 0, (int)axLen);
                }
                if (pxOff != 0 && BitConverter.ToUInt32(header, MirrorProtocol.O_PartExtraBytes) == MirrorProtocol.PartExtraBytes && pCount > 0)
                {
                    pxLen = (long)pCount * MirrorProtocol.PartExtraBytes;
                    if (pxOff < MirrorProtocol.HeaderBytes || pxOff + pxLen > limit) return false;
                    if (partExtras == null || partExtras.Length < pxLen) partExtras = new byte[Math.Max(pxLen, 64 * MirrorProtocol.PartExtraBytes)];
                    Marshal.Copy(view + (int)pxOff, partExtras, 0, (int)pxLen);
                }
            }
            Thread.MemoryBarrier();
            if (v15) { if (Marshal.ReadInt64(view, slotSeqAt) != slotSeq) return false; }   // the slot was rewritten during the copy
            else if (Marshal.ReadInt64(view, MirrorProtocol.O_Seq) != s1) return false;
            actorBytes = (int)aLen; boneBytes = (int)bUsed; partBytes = (int)pLen; effectBytes = fx ? (int)fBytes : 0; tables = true;
            actorExtraBytes = (int)axLen; partExtraBytes = (int)pxLen;
            if (planetsOk) { if (planets > 0) Buffer.BlockCopy(planetScratch, 0, Planets, 0, planets * MirrorProtocol.PlanetEntryBytes); PlanetCount = planets; }
            if (msRows > 0)
            {   // v1.7: swap scratch and live (no copy)
                var n = MaterialShaderNames; MaterialShaderNames = msNameScratch; msNameScratch = n;
                var r = MaterialShaderRows; MaterialShaderRows = msRowScratch; msRowScratch = r;
            }
            MaterialShaderNameCount = msNames; MaterialShaderRowCount = msRows;
            return true;
        }

        /// <summary>v1.5 control page: the newest complete UI image (0 = none / pre-v1.5 writer).</summary>
        public ulong ReadUiFrameLive() => (ulong)Marshal.ReadInt64(view, MirrorProtocol.CP_UiFrameLive);

        /// <summary>Seqlock copy of the 512-byte header only (v1.2 UI overlay polls it every Unity frame).</summary>
        public bool TryReadHeader(byte[] header)
        {
            long s1 = ReadSeq();
            if ((s1 & 1) != 0) return false;
            Marshal.Copy(view, header, 0, MirrorProtocol.HeaderBytes);
            Thread.MemoryBarrier();
            return Marshal.ReadInt64(view, MirrorProtocol.O_Seq) == s1 && BitConverter.ToUInt32(header, 0) == MirrorProtocol.Magic;
        }

        /// <summary>v1.2 CPU UI block: copy the latest complete slot (tight BGRA top-down rows) into pixels. False = none yet / torn.</summary>
        public bool TryReadUiSlot(ref byte[] pixels, out int width, out int height, out ulong uiFrameIndex)
        {
            width = height = 0; uiFrameIndex = 0;
            if ((uint)Marshal.ReadInt32(view, 0) != MirrorProtocol.UiBlockMagic) return false;
            Thread.MemoryBarrier();
            width = Marshal.ReadInt32(view, MirrorProtocol.UB_Width); height = Marshal.ReadInt32(view, MirrorProtocol.UB_Height);
            int pitch = Marshal.ReadInt32(view, MirrorProtocol.UB_Pitch), slots = Marshal.ReadInt32(view, MirrorProtocol.UB_SlotCount);
            int latest = Marshal.ReadInt32(view, MirrorProtocol.UB_LatestSlot); long slotBytes = (uint)Marshal.ReadInt32(view, MirrorProtocol.UB_SlotBytes);
            long bytes = (long)pitch * height;
            if (latest < 0 || latest >= slots || width <= 0 || height <= 0 || pitch != width * 4 || bytes > slotBytes) return false;
            int slotHeader = MirrorProtocol.UiSlotHeader + latest * MirrorProtocol.UiSlotHeaderBytes;
            long s1 = Marshal.ReadInt64(view, slotHeader); Thread.MemoryBarrier();
            if ((s1 & 1) != 0) return false;
            if (pixels == null || pixels.Length != bytes) pixels = new byte[bytes];
            Marshal.Copy(new IntPtr(view.ToInt64() + MirrorProtocol.UiBlockHeader + latest * slotBytes), pixels, 0, (int)bytes);
            uiFrameIndex = (ulong)Marshal.ReadInt64(view, slotHeader + 8);
            Thread.MemoryBarrier();
            return Marshal.ReadInt64(view, slotHeader) == s1;
        }

        /// <summary>Writer side: publish a full frame (header + actors + bones) under the seqlock.</summary>
        public void Publish(byte[] header, byte[] actors, int actorBytes, int actorOffset, byte[] bones, int boneBytes, int boneOffset)
            => Publish(header, actors, actorBytes, actorOffset, bones, boneBytes, boneOffset, null, 0, 0);
        public void Publish(byte[] header, byte[] actors, int actorBytes, int actorOffset, byte[] bones, int boneBytes, int boneOffset, byte[] parts, int partBytes, int partOffset)
            => Publish(header, actors, actorBytes, actorOffset, bones, boneBytes, boneOffset, parts, partBytes, partOffset, null, 0, 0);
        /// <summary>HDRP pass 4: the fake writer can also publish a round-2 planets table (bytes at planetOffset, the header's 468..479 set by the caller).</summary>
        public void Publish(byte[] header, byte[] actors, int actorBytes, int actorOffset, byte[] bones, int boneBytes, int boneOffset, byte[] parts, int partBytes, int partOffset, byte[] planets, int planetBytes, int planetOffset)
        {
            if (!writable) throw new InvalidOperationException("mapping is read-only");
            long seq = Marshal.ReadInt64(view, MirrorProtocol.O_Seq);
            if ((seq & 1) != 0) seq++;
            Marshal.WriteInt64(view, MirrorProtocol.O_Seq, seq + 1); // odd: writing
            Thread.MemoryBarrier();
            // header except the seq field
            Marshal.Copy(header, 0, view, MirrorProtocol.O_Seq);
            Marshal.Copy(header, MirrorProtocol.O_Seq + 8, view + (MirrorProtocol.O_Seq + 8), MirrorProtocol.HeaderBytes - (MirrorProtocol.O_Seq + 8));
            if (actorBytes > 0) Marshal.Copy(actors, 0, view + actorOffset, actorBytes);
            if (boneBytes > 0) Marshal.Copy(bones, 0, view + boneOffset, boneBytes);
            if (partBytes > 0) Marshal.Copy(parts, 0, view + partOffset, partBytes);
            if (planetBytes > 0 && planets != null) Marshal.Copy(planets, 0, view + planetOffset, planetBytes);
            Thread.MemoryBarrier();
            Marshal.WriteInt64(view, MirrorProtocol.O_Seq, seq + 2); // even: done
        }

        public void Dispose()
        {
            if (view != IntPtr.Zero) { UnmapViewOfFile(view); view = IntPtr.Zero; }
            if (handle != IntPtr.Zero) { CloseHandle(handle); handle = IntPtr.Zero; }
        }
    }
}

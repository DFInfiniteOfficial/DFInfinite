// DF Ocean Wave Set v1 - C# port (modern ocean, 2026-10-28). MUST stay identical to rebuild64/dx11_dev/src/ocean_wave.hpp and
// Source/server_host/src/dfhost/OceanWaves.java: the same 16 Gerstner components from the same xorshift32 stream (generation in
// double, components stored as float), omega quantised to multiples of 2pi/86400 (the field loops once per UTC day), the same
// 3-iteration fixed point for the gameplay height. The mirror reads mode / seed / scale / wave time from the v1.6 header, so the
// Crest surface it draws (DFOceanGerstnerInput.shader fed by PhasesAt) is the surface the client's physics floated on.
using System;
using UnityEngine;

namespace DFMirror
{
    public sealed class DFOceanWaves
    {
        public const int Components = 16;
        public const float SeaLevel = 214.8376f;
        public const float SeaTolerance = 0.75f;
        public const double DaySeconds = 86400.0;
        public const double TwoPi = 6.283185307179586;

        public struct Component { public float kdx, kdz, amp, chop, phase, omega, dx, dz, k; public double omegaD; }
        public readonly Component[] c = new Component[Components];
        public readonly uint seed; public readonly float scale;
        public float AmplitudeSum { get { float s = 0; for (int i = 0; i < Components; i++) s += c[i].amp; return s; } }

        struct Rng
        {
            uint x;
            public Rng(uint seed) { x = seed ^ 0x9E3779B9u; if (x == 0) x = 1; }
            public float Next() { x ^= x << 13; x ^= x >> 17; x ^= x << 5; return (float)(x & 0xFFFFFFu) / 16777216f; }
        }

        public DFOceanWaves(uint seed, float scale)
        {
            this.seed = seed; this.scale = scale;
            var r = new Rng(seed);
            float a0 = 360f * r.Next();
            for (int i = 0; i < Components; i++)
            {
                double u1 = r.Next(), u2 = r.Next(), u3 = r.Next(), u4 = r.Next();
                double L0 = 6.0 * Math.Pow(15.0, i / 15.0) * (1.0 + 0.15 * (u1 - 0.5));
                double wRaw = Math.Sqrt(9.81 * TwoPi / L0);
                double w = Math.Floor(wRaw * DaySeconds / TwoPi + 0.5) * TwoPi / DaySeconds;
                double kd = w * w / 9.81;
                double L = TwoPi / kd;
                double a = ((double)a0 + (u2 - 0.5) * 70.0) * (3.141592653589793 / 180.0);
                Component w0;
                w0.omega = (float)w; w0.omegaD = w; w0.k = (float)kd;
                w0.dx = (float)Math.Cos(a); w0.dz = (float)Math.Sin(a);
                w0.kdx = (float)(kd * (double)w0.dx); w0.kdz = (float)(kd * (double)w0.dz);
                w0.amp = (float)((double)scale * 0.005 * Math.Pow(L, 0.85) * (0.75 + 0.5 * u3));
                w0.chop = 0.6f * w0.amp;
                w0.phase = (float)(TwoPi * u4);
                c[i] = w0;
            }
        }

        public static double WaveTime(long utcMillis) { long day = 86400000L; long m = utcMillis % day; if (m < 0) m += day; return m / 1000.0; }

        /// <summary>phase0_i = phase_i - (omega_i t mod 2pi): the only time-dependent term (fed to the shaders).</summary>
        public void PhasesAt(double t, float[] p)
        {
            for (int i = 0; i < Components; i++)
            {
                double wt = (c[i].omegaD * t) % TwoPi;
                float v = (float)((double)c[i].phase - wt);
                if (v < 0) v += (float)TwoPi;
                p[i] = v;
            }
        }

        public Vector3 Displace(float[] ph, float x, float z)
        {
            float dx = 0, dy = 0, dz = 0;
            for (int i = 0; i < Components; i++)
            {
                float th = c[i].kdx * x + c[i].kdz * z + ph[i];
                float sn = (float)Math.Sin(th), cs = (float)Math.Cos(th);
                dy += c[i].amp * cs; dx -= c[i].chop * c[i].dx * sn; dz -= c[i].chop * c[i].dz * sn;
            }
            return new Vector3(dx, dy, dz);
        }

        /// <summary>Height of the displaced surface above the flat sea in the column (x, z) - DARKFALL coordinates.</summary>
        public float HeightAt(float[] ph, float x, float z)
        {
            float px = x, pz = z; Vector3 d = Vector3.zero;
            for (int it = 0; it < 3; it++) { d = Displace(ph, px, pz); px = x - d.x; pz = z - d.z; }
            d = Displace(ph, px, pz);
            return d.y;
        }

        public static bool IsSeaSurface(float flatY) => Mathf.Abs(flatY - SeaLevel) <= SeaTolerance;

        /// <summary>Reference vectors (compare with dfocean_wave_tests / java dfhost.OceanWaves).</summary>
        public static string ReferenceVectors()
        {
            var a = new DFOceanWaves(12345, 1f); var sb = new System.Text.StringBuilder("REF seed=12345 scale=1\n");
            long[] refUtc = { 1761609600000L, 1761650000123L, 1761695999999L };
            float[][] pts = { new[] { 0f, 0f }, new[] { 1000f, -500f }, new[] { -2500.5f, 12000.25f }, new[] { 123.4f, 567.8f }, new[] { 9999f, 9999f } };
            var ph = new float[Components];
            foreach (var u in refUtc) { a.PhasesAt(WaveTime(u), ph); foreach (var p in pts) sb.Append(string.Format(System.Globalization.CultureInfo.InvariantCulture, "REF {0} {1:F3} {2:F3} {3:F5}\n", u, p[0], p[1], a.HeightAt(ph, p[0], p[1]))); }
            var c0 = a.c[0];
            sb.Append(string.Format(System.Globalization.CultureInfo.InvariantCulture, "REF comp0 k={0:F7} omega={1:F7} amp={2:F6} phase={3:F6} dx={4:F6} dz={5:F6}\n", c0.k, c0.omega, c0.amp, c0.phase, c0.dx, c0.dz));
            return sb.ToString();
        }
    }
}

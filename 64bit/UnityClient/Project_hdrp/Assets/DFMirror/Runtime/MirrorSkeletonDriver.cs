// Drives an imported Darkfall skinned character (Assets/DFMirror/Characters/<model>/<model>.prefab, built by
// DFCharacterImport from Tools\convert_actors.py) from the mirror's per-frame bone poses.
//
// Conventions (must match the native writer, see MIRROR_PROTOCOL.md "Native notes" / "Unity notes"):
//  - bones[] is in the client's skeleton order (ReferenceBone order of the definition's first .sfam part; id == index).
//  - The prefab root IS the actor object: MirrorActors gives it the mirrored position/rotation and the mirrored scale, which
//    for skinned actors already contains the 0.0254 inch->metre factor. Everything below the root is in INCHES.
//  - bones[0] is a direct child of the root; its local TRS = the client's bone-0 model-space pose. Every other bone's local
//    TRS = the client's local-to-parent pose. Rotations are applied verbatim (Darkfall D3DX quaternion == Unity quaternion).
//  - Reference pose (refPos/refRot, used when no / mismatching bone data arrives): child = authored .sfm quaternion,
//    root = INVERSE of the authored quaternion (SF3DEngine 10326c90), exactly what the client's reference palette uses.
//  - Bind poses were computed from that same reference pose, so client pose == reference pose gives the undeformed mesh.
using DFMirror;
using UnityEngine;

public class MirrorSkeletonDriver : MonoBehaviour, IMirrorActorVisual
{
    public string model;
    public Transform[] bones;
    public int[] parents;
    public Vector3[] refPos;
    public Quaternion[] refRot;
    [Tooltip("Apply the mirrored per-bone scale (the client's palette matrices are normally unscaled).")] public bool applyBoneScale = true;

    [System.NonSerialized] public int framesApplied, framesRejected;
    bool warned;

    public void ApplyActor(in MirrorActorState s, MirrorReader reader)
    {
        if (bones == null || bones.Length == 0) return;
        if (!s.Skinned || s.boneCount == 0) return; // keep the last / reference pose
        if (s.boneCount != bones.Length)
        {
            // A different skeleton than the one imported for this model name: never scramble the mesh.
            framesRejected++;
            if (!warned) { warned = true; Debug.LogWarning($"[DFMirror] {model}: client sent {s.boneCount} bones, prefab has {bones.Length} - keeping the reference pose"); }
            return;
        }
        for (int i = 0; i < bones.Length; i++)
        {
            var b = bones[i];
            if (!b || !reader.TryGetBone(s, i, out var p, out var q, out var sc)) continue;
            float qn = q.x * q.x + q.y * q.y + q.z * q.z + q.w * q.w;
            if (!(qn > 1e-8f) || float.IsNaN(p.x) || float.IsNaN(p.y) || float.IsNaN(p.z)) continue;
            b.SetLocalPositionAndRotation(p, Quaternion.Normalize(q));   // one change notification instead of two
            if (applyBoneScale)
            {
                // the client's palette is normally unscaled: skip the write (a third notification per bone) when nothing changes
                var want = sc.sqrMagnitude > 1e-8f && !float.IsNaN(sc.x) ? sc : Vector3.one;
                if ((b.localScale - want).sqrMagnitude > 1e-10f) b.localScale = want;
            }
        }
        framesApplied++;
    }

    public void ResetPose()
    {
        if (bones == null || refPos == null || refRot == null) return;
        for (int i = 0; i < bones.Length && i < refPos.Length; i++)
            if (bones[i]) { bones[i].localPosition = refPos[i]; bones[i].localRotation = refRot[i]; bones[i].localScale = Vector3.one; }
    }
}

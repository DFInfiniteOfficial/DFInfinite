# Isolated visual layer handoff — 2026-10-25

Read IMPL.md (71 requests / 867 fields), INTEGRATION.md and BUILD_STATUS.md.

Implemented this continuation: controller-preserving physics attachment bridge on proposed middleware copies; bone/object relations; four-mode original eye-motion state machine; lagged ten-sample distance timers; independent local/global material semantics; corrected ork face/damage binding; active object pose reply; typed explicit failures for unimplemented query solvers; visual scale/part visibility. The integration script was updated for a concurrent actor-summary edit.

Everything stays under visual_dev. Main HANDOFF.md remains untouched because the explicit isolation rule overrides the general handoff rule. No -Apply, tests, game/server launches, main build or commits occurred.

The main middleware has NOT acquired this code. Compile status is reported separately. NativePhysics changes exist only in out/icheck until a later coordinator deliberately applies them. Existing gameplay services remain authoritative.

Remaining: original/runtime parity for frame/physics ordering, retired-object lookup, late controller edits during relations, collision scale/spatial reinsertion, whole-mesh controller reconstruction, pre-priority aim override, shader-info root layouts, shadow/device-reset paths, animation-audio controllers and the missing neighbouring requests/solvers listed in IMPL.md. Failure replies are transport coverage only. Particles, rain/snow render-box and procedural hit reactions remain out of scope.

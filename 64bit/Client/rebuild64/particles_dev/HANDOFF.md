# Isolated particle handoff — 2026-10-25

Read PARTICLES_IMPL.md and INTEGRATION.md. Owner permits writes only in rebuild64/particles_dev, standalone CMake compile only, no tests/client/main build/commits. Parent HANDOFF.md deliberately remains unchanged under that stricter boundary.

New library: particle_model (API-independent data/reference equations and disabled weather preview), particle_system (quad/explosion/render-box field masks + correct receipt families), particle_d3d9 (original shader/texture adapter), particle_random (recovered CRT/range law). Research artifacts and original hashes in evidence. Check script prepared current middleware/CMake copies under out/icheck, not applied. Library + copied middleware compile with x64 Release /W4 /WX. No running compiler left at handoff after final build completes.

Incomplete: standard/Tri1 entire simulation/draw; exact render-box line retention/wind/swing/periodic-impact geometry; camera/bone emitter relations; original batching/sorting; HDR/depth/motion target integration; exact shared time/RNG state. Weather preview default false; do not enable and call it faithful. Main client remains unchanged.

Next concrete steps: trace 0134ab40/standard+Tri1 constructors and triparticle.teq tables, then port exposed-strip/line recycling functions 013ddaf0/013dd350/013dd830/013ddf90 and both box builders 013c32a0/013c45b0. Current Ghidra helper labels are not proof: 0134a680 is texture assignment, not emitter simulation. Swing modify fixed 32768.0 confirmed directly in unpatched disassembly (constant 01624408). Finish rendering pass/relations with coordinator only after their isolation is lifted. See full coverage table for every relevant wire field.

Last compile: 2026-10-25T06:18:42.042023+00:00. Library SHA-256 4d4baa288f6c5457d3560e0a98c523a6ea28c9d4aebb70f89bf23a28b57007ba. See out/compile_report.json for input hashes and out/compile.log for compiler output. All compiler commands completed successfully; no tests, executable runs or Apply action.

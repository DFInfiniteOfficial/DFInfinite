# Isolated 64-bit rebuild — mandatory boundary

- Only this 64-bit client folder (64bit\Client of the workspace, the old C:\DFInfinite64) and the private servers in 64bit\Server may be modified. The 32-bit main build (32bit\ of the workspace, the old C:\DFStandalone0.31) is read-only, including its logs, configuration, processes, and databases; so is the workspace Git index.
- Paths are workspace-relative: scripts find the workspace root by walking up to dfi_paths.ps1 / dfi_paths.py, C++ gets the rebuild64 folder from CMake (native\df64_paths.hpp). Machine settings (Visual Studio, Unity, secrets) come from <workspace>\dfi.local.env; never write an absolute machine path.
- This workspace must contain real copies: no symlinks, junctions, hardlinks, or Git alternates. New build/runtime code must never reference the original project; copied legacy paths are inert reference material only.
- Never run copied legacy launchers, deployment scripts, server stacks, or game entry points without auditing their absolute paths and network destinations first. Copied configuration still refers to the original project and live services.
- All new build output, temporary files, compiler caches, JVM error files, and reports belong under rebuild64 in this workspace.
- Preserve original gameplay, assets, rendering, movement and wire formats. Do not substitute a different engine's behavior and call it equivalent.
- Keep the copied legacy files as a reference baseline. Implement the new port under rebuild64. Do not commit or deploy without an explicit request.
- Report milestones honestly: a 64-bit utility DLL or bootstrap is not a playable 64-bit client.

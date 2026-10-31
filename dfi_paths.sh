# dfi_paths.sh - workspace paths and machine settings for bash scripts that run on the workstation (Git Bash / WSL /
# Linux). Not for scripts that run on the VPS: those keep their /opt/... paths.
# Source it from any script in the tree (it finds the root by walking up from the script):
#   _d=$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd); while [ ! -f "$_d/dfi_paths.sh" ] && [ "$_d" != / ]; do _d=$(dirname "$_d"); done; . "$_d/dfi_paths.sh"
# Paths come from this file's own location; machine settings from dfi.local.env (see dfi.local.env.example).

DFI_ROOT=$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)

# ---- workspace layout (README.md "Layout")
DFI_GAME32="$DFI_ROOT/32bit/Client/Game"
DFI_CLIENT32_SRC="$DFI_ROOT/32bit/Client/Source"
DFI_LAUNCHER32="$DFI_ROOT/32bit/Client/Launcher"
DFI_PATCHER32="$DFI_ROOT/32bit/Client/Patcher"
DFI_PUBLISH32="$DFI_ROOT/32bit/Client/Publish"
DFI_WORLDBUILDER32="$DFI_ROOT/32bit/Client/Worldbuilder"
DFI_DFHOST="$DFI_ROOT/32bit/Server/dfhost"
DFI_SERVER_TOOLS32="$DFI_ROOT/32bit/Server/tools"
DFI_LINUX32="$DFI_ROOT/32bit/Server/linux"
DFI_ADMIN_PANEL="$DFI_ROOT/32bit/Server/admin_panel"
DFI_MASTER_LIST="$DFI_ROOT/32bit/Server/master_list"
DFI_LOGWATCH="$DFI_ROOT/32bit/Server/logwatch"
DFI_CLIENT64="$DFI_ROOT/64bit/Client"
DFI_REBUILD64="$DFI_ROOT/64bit/Client/rebuild64"
DFI_SERVER64="$DFI_ROOT/64bit/Server"
DFI_UNITY="$DFI_ROOT/64bit/UnityClient"
DFI_UNITY_WORLD="$DFI_ROOT/64bit/UnityClient/World"
DFI_RESEARCH="$DFI_ROOT/Research"
DFI_DECOMPILES="$DFI_ROOT/Research/Decompiles"
DFI_NATIVE_DUMPS="$DFI_ROOT/Research/NativeDumps"
DFI_NOTES="$DFI_ROOT/Research/Notes"
DFI_REPORTS64="$DFI_ROOT/Research/Reports64"
DFI_LOCAL="$DFI_ROOT/local"   # untracked machine data (secrets, outputs)

# ---- private folder: secrets + machine settings, kept OUTSIDE the workspace so it never travels with a copy.
# DFI_PRIVATE_DIR (environment), else the folder 'DFInfinite_Private' next to the workspace, else the workspace itself.
DFI_PRIVATE="${DFI_PRIVATE_DIR:-$(dirname "$DFI_ROOT")/DFInfinite_Private}"
[ -d "$DFI_PRIVATE" ] || DFI_PRIVATE=""
if [ -n "$DFI_PRIVATE" ] && [ -f "$DFI_PRIVATE/dfi.local.env" ]; then DFI_ENV_FILE="$DFI_PRIVATE/dfi.local.env"; else DFI_ENV_FILE="$DFI_ROOT/dfi.local.env"; fi

# ---- machine settings: environment variable > dfi.local.env (private folder, else workspace) > default
# dfi_setting NAME [DEFAULT]
dfi_setting() {
    local v="${!1:-}"
    if [ -z "$v" ] && [ -f "$DFI_ENV_FILE" ]; then
        v=$(sed -n "s/^[[:space:]]*$1[[:space:]]*=\(.*\)\$/\1/p" "$DFI_ENV_FILE" | tail -n 1 | sed 's/[[:space:]]\+#.*$//; s/^[[:space:]]*//; s/[[:space:]]*$//; s/\r$//')
    fi
    printf '%s' "${v:-${2:-}}"
}

# dfi_require NAME - prints the value or stops the script naming the missing setting
dfi_require() {
    local v; v=$(dfi_setting "$1")
    if [ -z "$v" ]; then
        echo "$1 is not set: add it to $DFI_ENV_FILE (see dfi.local.env.example) or export it" >&2
        exit 2
    fi
    printf '%s' "$v"
}

# dfi_win PATH - the Windows form of a path (unchanged where cygpath does not exist)
dfi_win() {
    if command -v cygpath >/dev/null 2>&1; then cygpath -w "$1"; else printf '%s' "$1"; fi
}

DFI_SECRETS=$(dfi_setting DFI_SECRETS_DIR "${DFI_PRIVATE:-$DFI_LOCAL}/secrets")
DFI_OUT=$(dfi_setting DFI_OUT_DIR "$DFI_LOCAL/out")

# dfi_jdk8 - JDK 8 home (DFI_JDK8, JAVA8_HOME, else the newest jdk8 folder under Program Files), empty when none
dfi_jdk8() {
    local v; v=$(dfi_setting DFI_JDK8 "${JAVA8_HOME:-}")
    if [ -z "$v" ]; then
        local pf
        for pf in "/c/Program Files" "/c/Program Files (x86)"; do
            [ -d "$pf" ] || continue
            v=$(ls -d "$pf"/*/jdk-8* "$pf"/*/jdk8* "$pf"/*/jdk1.8* "$pf"/*/zulu-8* 2>/dev/null | sort -r | while read -r j; do [ -f "$j/bin/javac.exe" ] && { echo "$j"; break; }; done)
            [ -n "$v" ] && break
        done
    fi
    printf '%s' "$v"
}

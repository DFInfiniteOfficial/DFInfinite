#!/usr/bin/env bash
# [audit 3 L1-13 / L1-23] Merge a stack.env TEMPLATE (linux/stack.env.main, Source/server_host/arena/vps/stack.env,
# Source/server_host/staging/stack.env) into the LIVE <root>/linux/stack.env without overwriting what is there:
#   * a key of the template that the live file lacks is added;
#   * DFI_JAVA_OPTS is merged token by token (commas/spaces): live tokens stay, template tokens that are missing are appended; a
#     token with the same -D / -X name but another value is reported as DIFFERS and the LIVE value is kept (never silently replaced);
#   * any other key with a different value is reported as DIFFERS; the live value is kept unless --take-template is given;
#   * live lines that the template does not mention (DFI_ROOT, DFI_PORT_OFFSET, DFI_GL_OPTS, DFI_READY_AI ...) are never touched.
#   linux/stack_env_merge.sh <template> <live stack.env>                   dry run: prints what would change, writes nothing
#   linux/stack_env_merge.sh <template> <live stack.env> --apply           writes (the old file is kept as stack.env.bak_<time>)
#   ... --apply --take-template                                            the template wins for DIFFERS keys (use after T3 review)
# Exit status: 0 = nothing to change (or applied), 3 = dry run found changes, 2 = usage.
set -eu
TPL="${1:?template}"; LIVE="${2:?live stack.env}"; shift 2
APPLY=0; TAKE=0
for a in "$@"; do case "$a" in --apply) APPLY=1 ;; --take-template) TAKE=1 ;; *) echo "unknown option $a" >&2; exit 2 ;; esac; done
[ -f "$TPL" ] || { echo "no template $TPL" >&2; exit 2; }
[ -f "$LIVE" ] || echo "(no live file $LIVE - it would be created from the template)"
out=$(mktemp); trap 'rm -f "$out"' EXIT
if [ -f "$LIVE" ]; then cp "$LIVE" "$out"; else : > "$out"; fi
changes=0
getval() { grep -E "^$1=" "$out" | tail -n 1 | cut -d= -f2-; }
setval() { # key value : replace the last line of that key or append
  local k=$1 v=$2 tmp; tmp=$(mktemp)
  if grep -qE "^$k=" "$out"; then
    awk -v k="$k" -v v="$v" 'BEGIN{FS=OFS="="} { lines[NR]=$0; if ($1==k) last=NR } END{ for(i=1;i<=NR;i++){ if(i==last) print k "=" v; else print lines[i] } }' "$out" > "$tmp"
  else cp "$out" "$tmp"; echo "$k=$v" >> "$tmp"; fi
  cat "$tmp" > "$out"; rm -f "$tmp"
}
tokname() { # -Dname=value -> -Dname ; -Xmx4g -> -Xmx ; -XX:+Foo -> -XX:Foo ; -XX:Name=val -> -XX:Name ; -Xloggc:file -> -Xloggc
  local t=$1
  case "$t" in
    -XX:[+-]*) echo "-XX:${t:5}" ;;
    -XX:*) echo "${t%%=*}" ;;
    -D*) echo "${t%%=*}" ;;
    -Xloggc:*) echo "-Xloggc" ;;
    -Xmx*|-Xms*|-Xss*) echo "${t:0:4}" ;;
    *) echo "$t" ;;
  esac
}
while IFS= read -r line; do
  case "$line" in DFI_[A-Z_]*=*) ;; *) continue ;; esac
  k=${line%%=*}; v=${line#*=}
  cur=$(getval "$k")
  if ! grep -qE "^$k=" "$out"; then echo "ADD     $k=$v"; setval "$k" "$v"; changes=$((changes + 1)); continue; fi
  if [ "$k" = DFI_JAVA_OPTS ]; then
    merged=$cur
    for t in $(echo "$v" | tr ',' ' '); do
      case ",$merged," in *",$t,"*) continue ;; esac
      n=$(tokname "$t"); clash=""
      for c in $(echo "$merged" | tr ',' ' '); do if [ "$(tokname "$c")" = "$n" ]; then clash=$c; break; fi; done
      if [ -n "$clash" ]; then
        if [ "$TAKE" = 1 ]; then merged=$(echo ",$merged," | sed "s|,$(printf '%s' "$clash" | sed 's/[][\.*^$|/]/\\&/g'),|,$(printf '%s' "$t" | sed 's/[\&|]/\\&/g'),|"); merged=${merged#,}; merged=${merged%,}; echo "TAKE    DFI_JAVA_OPTS token $clash -> $t"; changes=$((changes + 1))
        else echo "DIFFERS DFI_JAVA_OPTS token: live '$clash', template '$t' (live kept)"; fi
      else merged="${merged:+$merged,}$t"; echo "ADD     DFI_JAVA_OPTS token $t"; changes=$((changes + 1)); fi
    done
    [ "$merged" != "$cur" ] && setval DFI_JAVA_OPTS "$merged"
  elif [ "$cur" != "$v" ]; then
    if [ "$TAKE" = 1 ]; then echo "TAKE    $k: $cur -> $v"; setval "$k" "$v"; changes=$((changes + 1))
    else echo "DIFFERS $k: live '$cur', template '$v' (live kept; --take-template to switch)"; fi
  fi
done < "$TPL"
if [ "$changes" -eq 0 ]; then echo "nothing to change in $LIVE"; exit 0; fi
if [ "$APPLY" != 1 ]; then echo "(dry run: $changes change(s); add --apply to write $LIVE)"; exit 3; fi
if [ -f "$LIVE" ]; then cp -p "$LIVE" "$LIVE.bak_$(date +%Y%m%d_%H%M%S)"; fi
cat "$out" > "$LIVE"
echo "written $LIVE ($changes change(s))"

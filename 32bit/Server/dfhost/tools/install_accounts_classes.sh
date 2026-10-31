#!/bin/bash
# Installs the account-system classes (notes/account_system.md) from a clean scratch build into classes\, backing up every
# class it replaces into deployment_backups\<yyyyMMdd_HHmm>_accounts\classes\. Copies only the account-system classes
# (dfhost/frontend/Account*, FrontendHost*, dfhost/webgate/Account*, ClanWebHost*, Json); everything else in classes\ is untouched.
#   install_accounts_classes.sh <scratch build dir>
# It does NOT restart anything: the running hosts keep the classes they loaded; restart clanweb + frontend to use the new ones.
_d=$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd); while [ ! -f "$_d/dfi_paths.sh" ] && [ "$_d" != / ]; do _d=$(dirname "$_d"); done; . "$_d/dfi_paths.sh"
set -e
SRC=${1:?scratch build dir}
C=$DFI_DFHOST/classes
STAMP=$(date +%Y%m%d_%H%M)
BK=$DFI_DFHOST/deployment_backups/${STAMP}_accounts
mkdir -p "$BK/classes"
cd "$SRC"
n=0; b=0
for f in $(find dfhost/frontend dfhost/webgate -name "Account*.class" -o -name "FrontendHost*.class" -o -name "ClanWebHost*.class" -o -name "Json.class"); do
  if [ -f "$C/$f" ]; then
    cmp -s "$f" "$C/$f" && continue
    mkdir -p "$BK/classes/$(dirname "$f")"
    cp -p "$C/$f" "$BK/classes/$f"
    b=$((b+1))
  fi
  mkdir -p "$C/$(dirname "$f")"
  cp -p "$f" "$C/$f"
  echo "installed $f"
  n=$((n+1))
done
# the sources this build was made from, for the record
mkdir -p "$BK/src"
cp -p $DFI_DFHOST/src/dfhost/frontend/AccountStore.java $DFI_DFHOST/src/dfhost/frontend/FrontendHost.java \
      $DFI_DFHOST/src/dfhost/webgate/ClanWebHost.java $DFI_DFHOST/src/dfhost/webgate/AccountWeb.java \
      $DFI_DFHOST/src/dfhost/webgate/Json.java "$BK/src/"
echo "$n class file(s) installed, $b previous version(s) backed up in $BK"
echo "rollback: copy $BK/classes/* over $C (and delete the new files listed above), then restart clanweb + frontend"

# [auction house 2026-10-31, Research\Notes\AUCTION_HOUSE_DESIGN.md "Test data"] Fill the Auction House of a RUNNING 64-bit stack with
# test listings, bids and a 7-day price history, through the server's own GM commands (!ahgm seed / seedbids) and the normal listing,
# bid, fee, journal and save paths. Uses the transport-level test client dfhost.frontend.AuctionTest (no game client, no window).
#
#   tools\auction_seed.ps1                         3 seller characters on df64dev2 x 80 listings, then 15 bids each on the others' auctions
#   tools\auction_seed.ps1 -PerSeller 60 -Bids 10 -PortBase 47000 -Root <instance root>     (another instance)
#   tools\auction_seed.ps1 -Unseed                 one GM character runs !ahgm unseed: every seed listing is cancelled (items / bids go
#                                                  back to their owners' banks) and the seed price history is removed
#
# The sellers are NEW characters of the account (default df64dev2, an admin test account; never df64dev). A new character gets the
# Tester's Token (1,000,000 gold into its bank) which pays the listing fees and the bids. Character ids are kept in
# <Root>\state\auction\seed_sellers.txt so a second run (seedbids, unseed) logs the same characters in again.
param(
    [string] $Account = "df64dev2",
    [string[]] $Names = @("Marta Coinwright", "Borin Ironhand", "Ysolde Silkweave"),
    [int] $PerSeller = 80,
    [int] $Bids = 15,
    [int] $PortBase = 46000,
    [string] $Root = "",
    [string] $Classes = "",                  # default <server>\classes (what build.ps1 -Install installed)
    [switch] $Unseed
)
$ErrorActionPreference = "Stop"
. "$(& { $d = $PSScriptRoot; while ($d -and -not (Test-Path "$d\dfi_paths.ps1")) { $d = Split-Path $d }; $d })\dfi_paths.ps1"
if ($Account -eq "df64dev") { throw "never the owner's account df64dev" }
$server = Join-Path $DfiServer64 "server"
$R = if ($Root) { [IO.Path]::GetFullPath($Root) } else { $server }
$java = Join-Path $DfiRebuild64 "toolchain\jdk8\bin\java.exe"
$cp = "$(if ($Classes) { [IO.Path]::GetFullPath($Classes) } else { "$server\classes" });$DfiClient64\Build\All\test1048.jar"
$pw = Join-Path $DfiSecrets "df64_dev_password.txt"
$db = "$R\state\dbgate"
$ids = "$R\state\auction\seed_sellers.txt"
$logs = "$R\logs\auction_seed"
New-Item -ItemType Directory -Force $logs, (Split-Path $ids) | Out-Null

function Run($name, $character, $newName, $steps) {
    $a = @("-Ddfhost.proxy.catalogDir=$DfiServer64\catalog", "-cp", $cp, "dfhost.frontend.AuctionTest", "--port", "$PortBase", "--account", $Account,
        "--password-file", $pw, "--db", $db, "--steps", $steps)
    if ($character) { $a += @("--character", "$character") } else { $a += @("--character", "0", "--name", $newName) }
    $log = "$logs\$name.log"
    & $java @a *> $log
    $m = (Select-String -Path $log -Pattern "CHARACTER M=(\d+)" | Select-Object -First 1)
    $res = (Select-String -Path $log -Pattern "LINE (Seeding|Bidding|Unseeded)" | ForEach-Object { $_.Line -replace '^.*LINE ', '' }) -join " / "
    Write-Host ("{0}: exit {1} {2}" -f $name, $LASTEXITCODE, $res)
    Start-Sleep -Seconds 45   # the character's 40 s logout before the account logs in again
    if ($m) { return [int]$m.Matches[0].Groups[1].Value } else { return 0 }
}

$known = @{}
if (Test-Path $ids) { Get-Content $ids | ForEach-Object { $p = $_ -split "=", 2; if ($p.Count -eq 2) { $known[$p[0]] = [int]$p[1] } } }

if ($Unseed) {
    $first = @($known.Values)[0]
    if (-not $first) { throw "no seed seller characters in $ids" }
    Run "unseed" $first $null "wait:5,gm:unseed,wait:10,gm:status,quit" | Out-Null
    return
}

foreach ($n in $Names) {
    if ($known.ContainsKey($n)) {
        $m = Run "seed_$($known[$n])" $known[$n] $null "wait:5,gm:seed $PerSeller,wait:200,gm:status,quit"
    } else {
        $m = Run ("seed_" + ($n -replace ' ', '_')) 0 $n "use,wait:12,gm:seed $PerSeller,wait:200,gm:status,quit"
        if ($m -gt 0) { $known[$n] = $m; Add-Content -LiteralPath $ids -Value "$n=$m" }
    }
}
if ($Bids -gt 0) {
    foreach ($n in $Names) {
        if ($known.ContainsKey($n)) { Run "bids_$($known[$n])" $known[$n] $null "wait:5,gm:seedbids $Bids,wait:60,gm:status,quit" | Out-Null }
    }
}
Write-Host "logs: $logs ; audit: $R\state\auction\audit.log"

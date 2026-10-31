DARKFALL INFINITE ARENA - TEST CLIENT  (The Black Ring, test server @DFI_VPS_HOST@:22000)
=====================================================================================

What this is
  A small add-on next to your normal Darkfall Infinite install. It uses the game files the normal launcher already
  downloaded (nothing big to download), adds the arena's data (~13 MB, from the arena server) and the arena version of
  the New UI, and starts the game against the ARENA server. Your normal install, launcher, characters and settings for
  the main server are not changed.

Install
  1. Unzip this folder anywhere (for example your Desktop). Keep all files together.
  2. You need the normal Darkfall Infinite launcher's game install on this PC (the launcher's Library). If it is not
     there, the first start downloads the official game files (~9.5 GB) into the same place the launcher uses.

Run
  Double-click DarkfallArenaTest.exe. A console window opens:
    C = create an ARENA account (arena accounts are separate from the main server: pick a name and your own password)
    L = log in, pick your character (or N for a new one), then the game starts.
  Keep the console window open while you play. Close the normal game first: do not run both at the same time.
  Each start checks and links the arena game folder first (about 1 minute; nothing big is downloaded when the normal
  game is already installed).

In the game
  - Everybody arrives on the Lobby platform. Press F at a Team Stone: Join Blue / Join Red / Join Free-for-All.
  - Gear is free at the stalls (Armourer has full sets: buy one and the whole set lands in your backpack).
  - Press F at a Match Board to set up a match (Blue/Red = Team vs Team, Free-for-All = FFA); everyone listed presses F at
    a board again (or types !ready) to be READY. 10 s countdown, then FIGHT in the ring.
  - In a match spells need no reagents and bows need no arrows.
  - Chat commands (type them in chat, starting with "!"):
      !arena              status and help
      !arena join blue | red | ffa | none
      !arena start ffa | tvt
      !ready              ready / not ready
      !arena leave        leave the setup or forfeit the match
      !arena status       who is in the match

Trouble
  - Log: %APPDATA%\DarkfallArenaTest\client_stdout.log
  - The arena game folder: %LOCALAPPDATA%\DarkfallInfinite\Library\servers\@DFI_VPS_HOST@_22000\game (made by this tool;
    delete it to start over - the normal launcher does not use it).
  - Game settings on the arena are kept separately from the main server's (per server).

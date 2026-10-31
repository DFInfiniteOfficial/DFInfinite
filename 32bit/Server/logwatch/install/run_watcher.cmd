@echo off
rem DFI logwatch loop. Output goes to data\watcher.out (the watcher also keeps data\watcher.log itself).
set B=%USERPROFILE%\logwatch
"%B%\python\python.exe" "%B%\app\run.py" >> "%B%\data\watcher.out" 2>&1

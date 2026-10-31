@echo off
REM Generate navmeshes for selected tiles only, e.g.: RunWorldbuilder_Navmeshes_Tiles.bat t21 u19 s19_dungeon1
REM UNTESTED since the 2026-10-21 worldbuilder fixes; same setup as RunWorldbuilder_AllNavmeshes.bat (sandbox output).
REM INSTALL = the game folder (Client\Game), SRC = Client\Source - all found from this file's folder
for %%I in ("%~dp0..\Game") do set "INSTALL=%%~fI"
for %%I in ("%~dp0..\Source") do set "SRC=%%~fI"
set BIN=%INSTALL%\Build\All\Bin
set CP=%SRC%\override_wb;%INSTALL%\Build\All\test1048.jar;%BIN%\jgraph-2.0-java1.4.jar;%BIN%\swing-layout-1.0.4.jar;%BIN%\commons-collections-3.1.jar;%BIN%\javax.servlet.jar;%BIN%\resin.jar
set SFBASE=%INSTALL%\data\wb
cd /d "%BIN%"
"%INSTALL%\jre\bin\java_wb.exe" -Xmx1024m "-Djava.library.path=%BIN%" -cp "%CP%" spenefett.SFMainWorldbuilder -debug INFO -makenavmeshes %*

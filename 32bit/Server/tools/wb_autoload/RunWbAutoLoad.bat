@echo off
REM Worldbuilder test driver (WbAutoLoad) with the same setup as Source\RunWorldbuilder.bat (sandbox data root).
REM All arguments go to WbAutoLoad / SFMainWorldbuilder, e.g.
REM   RunWbAutoLoad.bat -autoload <sandbox>\xml-files\objectspace\built_tiles\s18\s18_lvl.xml -move 50662 101 6 0 4 ^
REM                     -add 50662 xml/prop/all/all_hay_pile001.xml 2708 252.1 -1640 0.5 -autosave -autoquit -delay 20
REM   RunWbAutoLoad.bat -makelevel s18          (native level converter bqz; -makelevel must be the LAST argument)
REM Java console -> data\worldbuilder_autoload_console.log ; engine log -> data\worldbuilder_1.log
REM See Source\notes\worldbuilder.md section 9.
REM paths from this file's place in the workspace (32bit\Server\tools\wb_autoload): game = 32bit\Client\Game
for %%I in ("%~dp0..\..\..\..") do set "DFI_ROOT=%%~fI"
set "INSTALL=%DFI_ROOT%\32bit\Client\Game"
set "BIN=%INSTALL%\Build\All\Bin"
set CP=%~dp0classes;%DFI_ROOT%\32bit\Client\Source\override_wb;%INSTALL%\Build\All\test1048.jar;%BIN%\jgraph-2.0-java1.4.jar;%BIN%\swing-layout-1.0.4.jar;%BIN%\commons-collections-3.1.jar;%BIN%\javax.servlet.jar;%BIN%\resin.jar
if not exist "%INSTALL%\jre\bin\java_wb.exe" python -I "%~dp0..\set_laa.py" "%INSTALL%\jre\bin\java.exe" "%INSTALL%\jre\bin\java_wb.exe"
set SFBASE=%INSTALL%\data\wb
cd /d "%BIN%"
REM WB_AFFINITY=<hex mask> runs the editor on fewer cores (test for the start-up shader-load race, notes section 9.2)
if not "%WB_AFFINITY%"=="" (
  start "" /wait /b /affinity %WB_AFFINITY% "%INSTALL%\jre\bin\java_wb.exe" -Xmx1024m -Djava.library.path=%BIN% -cp "%CP%" WbAutoLoad %* > "%INSTALL%\data\worldbuilder_autoload_console.log" 2>&1
  exit /b
)
"%INSTALL%\jre\bin\java_wb.exe" -Xmx1024m -Djava.library.path=%BIN% -cp "%CP%" WbAutoLoad %* > "%INSTALL%\data\worldbuilder_autoload_console.log" 2>&1

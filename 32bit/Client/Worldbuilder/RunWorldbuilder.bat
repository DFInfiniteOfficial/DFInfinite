@echo off
REM Darkfall world editor (spenefett.SFMainWorldbuilder, native app type 3). See Source\notes\worldbuilder.md
REM - native config : Build\All\Bin\worldbuilder.xml (read from the working directory)
REM - data root     : the SANDBOX data\wb\Data\Dev\dfdata (native base path = %SFBASE%\Data\Dev\), NOT data\dev\dfdata.
REM                   Create it once with: python -I 32bit\Server\tools\wb_sandbox.py create
REM                   Tile objectspaces   : java -cp 32bit\Server\tools\wb_import\classes WbImportLevels -all
REM                   See / publish edits : python -I 32bit\Server\tools\wb_sandbox.py status ^| publish
REM - Java config   : <data root>\xml-files\config\configuration_wb.xml (hardcoded in khl)
REM - editor prefs  : <data root>\worldbuilder\worldbuilder_configuration.xml
REM - engine log    : data\worldbuilder_1.log ; Java console: data\worldbuilder_console.log
REM Client\Source\override_wb must stay FIRST on the class path (patched khl/ag: module name fix).
REM Do NOT add Bin\xercesImpl.jar / xmlParserAPIs.jar (AbstractMethodError against the JRE parser).
REM java_wb.exe = jre\bin\java.exe with the LARGEADDRESSAWARE flag (Server\tools\set_laa.py). With plain java.exe the
REM 32-bit process runs out of address space for Direct3D ("Could not get a preferred device" at -Xmx768m, "DEVICE OUT
REM OF MEMORY" after loading one tile at -Xmx512m).
REM Extra arguments are passed through (e.g. -debug VERBOSE).
REM INSTALL = the game folder (Client\Game), SRC = Client\Source, TOOLS = Server\tools - all found from this file's folder
for %%I in ("%~dp0..\Game") do set "INSTALL=%%~fI"
for %%I in ("%~dp0..\Source") do set "SRC=%%~fI"
for %%I in ("%~dp0..\..\Server\tools") do set "TOOLS=%%~fI"
set BIN=%INSTALL%\Build\All\Bin
set CP=%SRC%\override_wb;%INSTALL%\Build\All\test1048.jar;%BIN%\jgraph-2.0-java1.4.jar;%BIN%\swing-layout-1.0.4.jar;%BIN%\commons-collections-3.1.jar;%BIN%\javax.servlet.jar;%BIN%\resin.jar
if not exist "%INSTALL%\data\wb\Data\Dev\dfdata\xml-files" (
  echo Worldbuilder sandbox missing. Run: python -I "%TOOLS%\wb_sandbox.py" create
  pause
  exit /b 1
)
if not exist "%INSTALL%\jre\bin\java_wb.exe" python -I "%TOOLS%\set_laa.py" "%INSTALL%\jre\bin\java.exe" "%INSTALL%\jre\bin\java_wb.exe"
REM The native engine takes its data root from SFBASE: %SFBASE%\Data\Dev\ = data\wb\Data\Dev\
set SFBASE=%INSTALL%\data\wb
set DBG=-debug INFO
if not "%~1"=="" set DBG=%*
cd /d "%BIN%"
"%INSTALL%\jre\bin\java_wb.exe" -Xmx1024m "-Djava.library.path=%BIN%" -cp "%CP%" spenefett.SFMainWorldbuilder %DBG% > "%INSTALL%\data\worldbuilder_console.log" 2>&1

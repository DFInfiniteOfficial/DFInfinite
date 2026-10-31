@echo off
rem Local model server for the watcher's plain-English summaries. 127.0.0.1 only, one request at a time.
rem --sleep-idle-seconds 600: after 10 idle minutes the model is unloaded (GPU and RAM free); the next request reloads it.
rem GPU layers: tries all layers on the Arc first; if the card cannot take them (this PC had only ~4 GB of free
rem Windows commit memory on 2026-10-22 and could not) it falls back to fewer layers, finally CPU only.
set B=%USERPROFILE%\logwatch
if not exist "%B%\data" mkdir "%B%\data"
rem already serving? (the task is re-triggered every 5 minutes; never start a second copy)
netstat -ano | findstr /C:"127.0.0.1:8765" | findstr LISTENING >nul && exit /b 0
cd /d "%B%\llama"
for %%N in (99 22 12 0) do (
  echo %date% %time% starting llama-server with -ngl %%N >> "%B%\data\llama.log"
  llama-server.exe -m "%B%\models\granite-4.2-8b-Q4_K_M.gguf" --host 127.0.0.1 --port 8765 -c 8192 -np 1 -ngl %%N --sleep-idle-seconds 600 --no-webui >> "%B%\data\llama.log" 2>&1
  timeout /t 5 /nobreak >nul
)

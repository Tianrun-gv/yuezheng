@echo off
rem start.cmd            grade with the local model (GPU), demo data
rem start.cmd --replay   play back recorded grading (no GPU), demo data
rem start.cmd --mysql    real use: MySQL, no demo accounts
cd /d "%~dp0"
python -B tools\start.py %*
if errorlevel 1 pause

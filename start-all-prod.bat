@echo off
chcp 65001>nul
rem 朝夕护行 · 本地演示（前端生产构建，默认 4173）
call "%~dp0scripts\start-all.bat" -Production %*

@echo off
rem 一键启动博客后台：启动本地服务并打开后台页面
cd /d "%~dp0"
start "博客后台服务（关闭此窗口即停止）" cmd /c "node tools\blog-admin\server.mjs"
timeout /t 2 >nul
start "" http://127.0.0.1:8092/admin.html

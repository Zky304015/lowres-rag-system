@echo off
chcp 65001 >nul
rem 一键启动：分别开新窗口运行后端与前端
echo [一键启动] 后端窗口 + 前端窗口
start "lowres-rag 后端 (8000)" cmd /k "%~dp0start-backend.bat"
timeout /t 2 >nul
start "lowres-rag 前端 (5173)" cmd /k "%~dp0start-frontend.bat"
echo 两个服务已在独立窗口启动；浏览器访问 http://localhost:5173

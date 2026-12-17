@echo off
chcp 65001 >nul
setlocal
rem 前端：Vue3 + Vite，端口 5173
cd /d "%~dp0..\frontend"
if not exist node_modules (
  echo [前端] 首次运行，安装依赖 ...
  npm install
)
echo [前端] 启动 Vite 开发服务器 ...
npm run dev
endlocal

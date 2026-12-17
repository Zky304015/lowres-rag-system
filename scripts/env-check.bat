@echo off
chcp 65001 >nul
setlocal
echo ============================================
echo  低资源 RAG 系统 · 运行环境自检
echo ============================================

echo.
echo [1/5] JDK（项目要求 17 或 21）
java -version 2>&1 || echo   [缺失] 未检测到 java，请安装 JDK 17/21 并配置 PATH

echo.
echo [2/5] Maven（后端构建与启动）
where mvn >nul 2>&1 && (mvn -v 2>&1 | findstr /n . | findstr "^1:") || echo   [缺失] 未检测到 mvn，可安装 Maven 或在 IDEA 中用内置 Maven 启动后端

echo.
echo [3/5] Node.js（前端开发）
where node >nul 2>&1 && node -v || echo   [缺失] 未检测到 node，请安装 Node.js 18+

echo.
echo [4/5] npm
where npm >nul 2>&1 && npm -v || echo   [缺失] 未检测到 npm

echo.
echo [5/5] Python（可选：语义编码器，缺失时降级字面相似度）
where python >nul 2>&1 && python --version || echo   [跳过] 未检测到 python，重排将走字面相似度兜底

echo.
echo 自检结束。后端默认端口 8000，前端默认端口 5173。
endlocal

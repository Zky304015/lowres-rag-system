@echo off
chcp 65001 >nul
setlocal
rem 后端：Spring Boot，端口 8000
cd /d "%~dp0.."
echo [后端] 启动 Spring Boot 应用 ...
echo 依赖首次拉取可能需要几分钟；启动成功后接口地址 http://localhost:8000
where mvn >nul 2>&1
if errorlevel 1 (
  echo [提示] 未检测到 Maven 命令：请在 IDEA 中打开本目录运行 LowresRagApplication，
  echo        或安装 Maven 后重新执行本脚本。
  pause
  exit /b 1
)
mvn spring-boot:run
endlocal

# GitHub 仓库推送说明

- 仓库地址：https://github.com/Zky304015/lowres-rag-system.git
- 本地主分支：`main`（与 `dev` 同点，提交 `a207f3f`）
- 论文封面与文末、DEMO 脚本中的源码链接已回填为上述地址。

## 推送步骤（在能稳定访问 GitHub 的网络下执行）

1. 打开终端，进入项目根目录：

   ```
   cd /d "D:\学习文件\作业\专业作业\人工智能\期末作业\lowres-rag"
   ```

2. 推送主分支：

   ```
   git push -u origin main
   ```

3. 首次推送会弹出 Git Credential Manager 的 "Connect to GitHub" 窗口，用 GitHub 账号（Zky304015）登录并授权；授权通过后凭据会被保存，后续推送不再重复授权。

4. 推送完成后，在 GitHub 仓库页面确认 `main` 分支包含 `src/`、`frontend/`、`docs/`、`data/eval/`、`reports/` 等目录。

## 说明

- `target/`、`frontend/node_modules/`、`frontend/dist/`、`data/processed/`、`data/raw/`、`data/snapshot/`、`reports/` 已在 `.gitignore` 中排除，不入库。
- 若命令行长时间卡在 "Connect to GitHub" 或端口 443 连接超时：先切换到能稳定访问 GitHub 的网络（如手机热点或已开代理的环境），再重试；必要时可在 GitHub 设置中生成 Personal Access Token（勾选 `repo` 权限），推送时凭据窗口选择用 Token 登录。
- 本地提交记录已就绪，共领先远程 25 个提交；推送成功后论文中的仓库链接即生效。

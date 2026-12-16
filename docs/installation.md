# 从空目录到首次登录

分别克隆 [后端](https://github.com/chenzhenhao72/dji-rental-erp) 和 [前端](https://github.com/chenzhenhao72/dji-rental-erp-web)，在各自目录操作。

## 1. 后端与 Docker Compose

在后端仓库根目录执行（JDK 8、Maven 3、Docker Compose v2、OpenSSL）：

```sh
sh init-env.sh
mvn test-compile && mvn test
git status --short
# 确认工作区干净后打包
mvn clean package -Dmaven.test.skip=true
docker compose up -d
docker compose ps
```

首次启动会创建 MySQL 空库、权限、管理员和 Redis。后端监听 127.0.0.1:8080。启动前端后使用 `admin` 和本机 `.env` 中的 `INITIAL_PASSWORD` 登录，立即修改密码。不要把该文件或登录截图发到 Issue。

`init-env.sh` 随机生成独立凭据，拒绝覆盖已有 `.env`。首次启动可能需要约一分钟。用 `docker compose logs --tail=50 api` 检查启动情况，分享前先脱敏。数据库脚本仅在新卷初始化时运行。停止用 `docker compose down`，保留数据卷。已有数据库升级前先备份，切勿直接导入空库脚本或删除卷。

## 2. 前端

在前端仓库根目录执行（Node.js 24、pnpm 11）：

```sh
cp .env.example .env.local
pnpm install --frozen-lockfile
pnpm test
pnpm dev
```

在浏览器打开 http://localhost:5173 。默认通过 Vite 将 /api 代理到 127.0.0.1:8080。

## 3. 生产构建

前端运行 `git status --short`，确认干净后执行 `pnpm run build`。将 dist 内容部署到 Nginx 静态目录；前端仓库 nginx.conf 是同机反代示例，保留 /api 路径。上线前启用 HTTPS、设置 APP_DOMAIN、APP_SCHEME=https、AUTH_COOKIE_SECURE=true，核查权限与备份。不要将数据库、Redis 或 Vite 开发服务暴露到公网。

## 4. 验证

管理员登录后，在设备分类中建立演示分类，设置一天和三天租金，并录入一台虚构设备。检查设备定价、设备档案、租赁订单、存储卡台账页面。测试时不要下真实物流单。

# 配置指南

## 后端

- `.env` 由 init-env.sh 生成。DB_PASSWORD、MYSQL_ROOT_PASSWORD、REDIS_PASSWORD 分别用于数据库应用账号、数据库管理与缓存；JWT_SECRET 用于令牌，INTEGRATION_CREDENTIALS_KEY 用于集成凭据加密。备份密钥，已有数据时勿直接替换加密密钥。INITIAL_PASSWORD 只用于新卷初始化。
- API_PORT 默认 8080，APP_DOMAIN 默认 localhost:5173。Compose 将 API 绑定到回环地址。直接运行 JAR 时还需自行准备数据库和 Redis 并导出环境变量。
- 选填项写入后端 `integrations.env`，参照 integrations.env.example，修改后运行 `docker compose up -d --force-recreate api`。RETURN_CONSIGNEE、RETURN_PHONE、RETURN_ADDRESS 会展示给查询归还信息的客户，只填对外业务信息。
- STORAGE_PROVIDER 默认 disabled。选择 r2 或 oss 后同时配置对应前缀下的凭据、桶、端点和公开资源地址。
- 闲鱼：自备 XIANYU_APP_KEY、XIANYU_APP_SECRET 或卖家端 XIANYU_MTOP_APP_KEY。入库双方单独配置相同高熵 XIANYU_INGEST_KEY，并保持签名校验。CARD_SELLER_IDS 是英文逗号分隔的授权店铺 ID，留空禁用存储卡店铺绑定。自动同步另需开启相应业务开关。
- 顺丰：SF_CLIENT_CODE 与沙箱校验码独立配置，默认关闭下单与费用同步。京东导入与可选 Playwright 服务不随 Compose 启动。所有第三方接口需要自行取得服务权限。不要在公开仓库提交 Cookie。
- 计划任务默认受 ERP_BACKGROUND_TASKS_ENABLED 和各模块开关控制；启用前检查时区、目标及账号。配置键以 application.yml 为准。

## 前端

VITE_API_PROXY_TARGET 仅控制开发代理。VITE_API_BASE_URL 默认空字符串，推荐同源 /api；跨域时填写 API 源站，不要重复追加 /api，并配置后端 CORS 与 Cookie。所有 VITE_ 变量均视为公开信息。

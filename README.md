# DJI 租赁 ERP · 后端

![Java](https://img.shields.io/badge/Java-8-315d98) ![Spring Boot](https://img.shields.io/badge/Spring_Boot-2.7.18-518639) [![MIT](https://img.shields.io/badge/license-MIT-253047)](LICENSE) [![CI](https://github.com/chenzhenhao72/dji-rental-erp/actions/workflows/ci.yml/badge.svg)](https://github.com/chenzhenhao72/dji-rental-erp/actions/workflows/ci.yml)

面向相机、无人机和配件租赁团队。从查档期、计算租金，到发货、归还、维修和利润结算，按设备和订单跟踪每一步。

[后端](https://github.com/chenzhenhao72/dji-rental-erp) · [前端](https://github.com/chenzhenhao72/dji-rental-erp-web) · [安装部署](docs/installation.md) · [配置](docs/configuration.md) · [赞助](docs/sponsor.md)

## 核心功能

| 工作场景 | 功能 |
| --- | --- |
| 接单与排期 | 设备档案、阶梯定价、排期冲突检查、订单和配件 |
| 发货与归还 | 物流跟踪、转寄、扫码工作台、随心换权益 |
| 独立销售 | 存储卡商品、成本快照、销售台账、售后与财务权限 |
| 财务与管理 | 免押固定费用、利润分成、工资、审计日志 |
| 外部平台 | 闲鱼订单同步、京东物流、顺丰、对象存储，需自行配置 |

## 系统架构

```mermaid
flowchart LR
  A[Vue 3 工作台] -->|/api| B[Spring Boot 2.7]
  B --> C[(MySQL 8)]
  B --> D[(Redis 7)]
  B -.按需启用.-> E[物流 / 订单平台 / 对象存储]
```

## 系统预览

在独立演示库中录入五种虚构设备，按不同租期展示套餐价格。

![设备定价工作台](docs/images/price.png)

## 快速开始

先启动后端，再运行前端。本仓库提供 Docker Compose。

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

## 常见问题

- **登录页报 502？** 检查 API 是否已启动、代理目标和端口是否一致。
- **没有订单或设备？** 空库不导入业务数据，先创建设备分类、价格和设备。
- **上传或物流功能不可用？** 默认未接入外部账号。请阅读[配置指南](docs/configuration.md)，不要把密钥放入前端。

[参与贡献](CONTRIBUTING.md) · [安全报告](SECURITY.md) · [版本记录](CHANGELOG.md)

## ☕ 支持与赞助

如果这个项目对你有所帮助，欢迎点一个 Star ⭐，也可以请作者喝一杯咖啡。

你的支持是我持续维护、优化和开发新功能的动力。

感谢每一位支持本项目的朋友！

| 微信支付 | 支付宝 |
|:---:|:---:|
| <img src="docs/images/sponsor/wechat.jpg" width="220" alt="微信支付收款码"> | <img src="docs/images/sponsor/alipay.jpg" width="220" alt="支付宝收款码"> |

赞助完全自愿，不影响任何功能的使用。付款前请在支付应用中核对收款人。


## 许可与声明

原创代码采用 [MIT](LICENSE) 许可，可商用和修改，分发时保留版权及许可声明。[第三方依赖](THIRD_PARTY.md)、品牌及赞助图片另计。本项目由社区独立开发，与 DJI 官方无隶属或背书关系。

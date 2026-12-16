SET NAMES utf8mb4;
/*!40101 SET @OLD_CHARACTER_SET_CLIENT=@@CHARACTER_SET_CLIENT */;
/*!40101 SET @OLD_CHARACTER_SET_RESULTS=@@CHARACTER_SET_RESULTS */;
/*!40101 SET @OLD_COLLATION_CONNECTION=@@COLLATION_CONNECTION */;
/*!50503 SET NAMES utf8mb4 */;
/*!40103 SET @OLD_TIME_ZONE=@@TIME_ZONE */;
/*!40103 SET TIME_ZONE='+00:00' */;
/*!40014 SET @OLD_UNIQUE_CHECKS=@@UNIQUE_CHECKS, UNIQUE_CHECKS=0 */;
/*!40014 SET @OLD_FOREIGN_KEY_CHECKS=@@FOREIGN_KEY_CHECKS, FOREIGN_KEY_CHECKS=0 */;
/*!40101 SET @OLD_SQL_MODE=@@SQL_MODE, SQL_MODE='NO_AUTO_VALUE_ON_ZERO' */;
/*!40111 SET @OLD_SQL_NOTES=@@SQL_NOTES, SQL_NOTES=0 */;
/*!40101 SET @saved_cs_client     = @@character_set_client */;
/*!50503 SET character_set_client = utf8mb4 */;
CREATE TABLE `audit_log` (
  `id` bigint NOT NULL,
  `module` varchar(50) NOT NULL COMMENT '模块: 分账管理/租赁订单/设备档案/用户管理等',
  `action` varchar(50) NOT NULL COMMENT '操作: 新增/修改/删除/分账计算/发货等',
  `target` varchar(200) DEFAULT NULL COMMENT '操作目标，如 订单DEMO',
  `detail` text COMMENT '详情（JSON）',
  `operator_name` varchar(50) DEFAULT NULL COMMENT '操作人名称',
  `create_time` datetime DEFAULT CURRENT_TIMESTAMP,
  `create_user` bigint DEFAULT NULL,
  `modify_time` datetime DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
  `modify_user` bigint DEFAULT NULL,
  `delete_status` tinyint NOT NULL DEFAULT '0' COMMENT '0-正常，1-删除',
  PRIMARY KEY (`id`),
  KEY `idx_module` (`module`),
  KEY `idx_create_time` (`create_time`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='通用操作审计日志';
/*!40101 SET character_set_client = @saved_cs_client */;
/*!40101 SET @saved_cs_client     = @@character_set_client */;
/*!50503 SET character_set_client = utf8mb4 */;
CREATE TABLE `cash_flow` (
  `id` bigint NOT NULL,
  `type` tinyint NOT NULL COMMENT '1=入账, 2=出账',
  `amount` decimal(12,2) NOT NULL COMMENT '金额',
  `occur_time` datetime NOT NULL COMMENT '资金流动日期',
  `description` varchar(500) DEFAULT '' COMMENT '用途/来源说明',
  `pay_method` varchar(20) DEFAULT '' COMMENT '支付方式: WECHAT/ALIPAY/CASH/BANK',
  `bill_no` varchar(100) DEFAULT '' COMMENT '账单号',
  `bank_info` varchar(200) DEFAULT '' COMMENT '银行信息（银行卡时填写）',
  `history_source_site` varchar(64) DEFAULT NULL,
  `history_source_table` varchar(64) DEFAULT NULL,
  `history_source_id` varchar(128) DEFAULT NULL,
  `history_import_batch_id` varchar(64) DEFAULT NULL,
  `history_source_hash` char(64) DEFAULT NULL,
  `create_time` datetime DEFAULT CURRENT_TIMESTAMP,
  `create_user` bigint DEFAULT NULL,
  `modify_time` datetime DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
  `modify_user` bigint DEFAULT NULL,
  `delete_status` tinyint DEFAULT '0',
  UNIQUE KEY `uk_legacy_history_source` (`history_source_site`,`history_source_table`,`history_source_id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;
/*!40101 SET character_set_client = @saved_cs_client */;
/*!40101 SET @saved_cs_client     = @@character_set_client */;
/*!50503 SET character_set_client = utf8mb4 */;
CREATE TABLE `deposit_platform` (
  `id` bigint NOT NULL AUTO_INCREMENT,
  `name` varchar(50) NOT NULL COMMENT '免押平台名称',
  `code` varchar(20) NOT NULL COMMENT '免押平台代码',
  `fee_rate` decimal(10,4) DEFAULT NULL COMMENT '手续费率（小数，如 0.016 表示1.6%）',
  `fixed_fee` decimal(12,3) NOT NULL DEFAULT '0.000' COMMENT '每张新订单固定免押费用（元）',
  `remark` varchar(255) DEFAULT NULL COMMENT '备注',
  `is_default` tinyint(1) DEFAULT '0' COMMENT '是否默认（1=默认）',
  `sort_order` int NOT NULL DEFAULT '0' COMMENT '父平台展示顺序，数值越小越靠前',
  `create_time` datetime DEFAULT NULL,
  `create_user` bigint DEFAULT NULL,
  `modify_time` datetime DEFAULT NULL,
  `modify_user` bigint DEFAULT NULL,
  `delete_status` tinyint DEFAULT '0',
  PRIMARY KEY (`id`),
  KEY `uk_deposit_code` (`code`,`delete_status`)
) ENGINE=InnoDB  DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;
/*!40101 SET character_set_client = @saved_cs_client */;
/*!40101 SET @saved_cs_client     = @@character_set_client */;
/*!50503 SET character_set_client = utf8mb4 */;
CREATE TABLE `eq_category` (
  `id` bigint NOT NULL,
  `name` varchar(50) NOT NULL COMMENT '分类名称：标准版/全能套装/pro版',
  `code` varchar(50) NOT NULL COMMENT '分类编码',
  `description` varchar(255) DEFAULT NULL COMMENT '分类描述',
  `sort` int DEFAULT '0',
  `status` tinyint DEFAULT '1',
  `price_1d` decimal(10,2) DEFAULT NULL COMMENT '1天租赁价',
  `price_3d` decimal(10,2) DEFAULT NULL COMMENT '3天租赁价',
  `price_7d` decimal(10,2) DEFAULT NULL COMMENT '7天租赁价',
  `price_14d` decimal(10,2) DEFAULT NULL COMMENT '14天套餐价',
  `price_30d` decimal(10,2) DEFAULT NULL COMMENT '30天套餐价',
  `create_time` datetime DEFAULT CURRENT_TIMESTAMP,
  `create_user` bigint DEFAULT NULL,
  `modify_time` datetime DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
  `modify_user` bigint DEFAULT NULL,
  `delete_status` tinyint DEFAULT '0',
  `image` varchar(512) DEFAULT NULL COMMENT '设备/分类展示图',
  `deposit_price` decimal(10,2) DEFAULT NULL COMMENT '押金价格',
  `exchange_price` decimal(10,2) DEFAULT NULL COMMENT '换新价格',
  PRIMARY KEY (`id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;
/*!40101 SET character_set_client = @saved_cs_client */;
/*!40101 SET @saved_cs_client     = @@character_set_client */;
/*!50503 SET character_set_client = utf8mb4 */;
CREATE TABLE `eq_equipment` (
  `id` bigint NOT NULL,
  `sn` varchar(100) NOT NULL COMMENT '设备序列号',
  `category_id` bigint NOT NULL COMMENT '所属分类ID',
  `name` varchar(100) NOT NULL COMMENT '设备名称',
  `current_holder_type` varchar(20) DEFAULT NULL COMMENT '当前持有人类型：EMPLOYEE-员工，CUSTOMER-租客',
  `current_holder_user_id` bigint DEFAULT NULL COMMENT '当前持有人用户ID（员工时有值）',
  `current_holder_name` varchar(64) DEFAULT NULL COMMENT '当前持有人展示名称',
  `status` varchar(20) DEFAULT 'AVAILABLE' COMMENT '状态：AVAILABLE可租/RENTED已租/MAINTENANCE维修/BROKEN报废',
  `activate_date` date DEFAULT NULL COMMENT '激活日期',
  `warranty_start` date DEFAULT NULL COMMENT '保修开始日期',
  `warranty_end` date DEFAULT NULL COMMENT '保修截止日期',
  `purchase_date` date DEFAULT NULL COMMENT '购买日期',
  `price` decimal(10,2) DEFAULT NULL COMMENT '购买价格',
  `purchaser_user_id` bigint DEFAULT NULL COMMENT '购买方用户ID（档案归属，不参与计算）',
  `purchaser` varchar(128) DEFAULT NULL COMMENT '购买方（仅档案信息，不参与计算）',
  `description` varchar(500) DEFAULT NULL COMMENT '备注描述',
  `create_time` datetime DEFAULT CURRENT_TIMESTAMP,
  `create_user` bigint DEFAULT NULL,
  `modify_time` datetime DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
  `modify_user` bigint DEFAULT NULL,
  `delete_status` tinyint DEFAULT '0',
  PRIMARY KEY (`id`),
  KEY `sn` (`sn`) USING BTREE,
  KEY `idx_eq_equipment_purchaser_user` (`purchaser_user_id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;
/*!40101 SET character_set_client = @saved_cs_client */;
/*!40101 SET @saved_cs_client     = @@character_set_client */;
/*!50503 SET character_set_client = utf8mb4 */;
CREATE TABLE `logistics_company` (
  `id` bigint NOT NULL,
  `name` varchar(50) NOT NULL COMMENT '物流公司名称',
  `code` varchar(50) NOT NULL COMMENT '物流公司编码',
  `contact` varchar(50) DEFAULT NULL COMMENT '联系人',
  `mobile` varchar(20) DEFAULT NULL COMMENT '联系电话',
  `address` varchar(255) DEFAULT NULL COMMENT '地址',
  `description` varchar(500) DEFAULT NULL COMMENT '备注',
  `sf_phone_suffixes` varchar(255) DEFAULT NULL COMMENT '顺丰查询尾号策略；CUSTOMER表示订单客户手机号后四位',
  `sort` int DEFAULT '0',
  `status` tinyint DEFAULT '1',
  `create_time` datetime DEFAULT CURRENT_TIMESTAMP,
  `create_user` bigint DEFAULT NULL,
  `modify_time` datetime DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
  `modify_user` bigint DEFAULT NULL,
  `delete_status` tinyint DEFAULT '0',
  PRIMARY KEY (`id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;
/*!40101 SET character_set_client = @saved_cs_client */;
/*!40101 SET @saved_cs_client     = @@character_set_client */;
/*!50503 SET character_set_client = utf8mb4 */;
CREATE TABLE `niuniu_account_config` (
  `id` bigint NOT NULL,
  `username` varchar(100) NOT NULL COMMENT '牛牛登录账号',
  `password_ciphertext` varchar(500) NOT NULL COMMENT 'AES-GCM加密后的牛牛登录密码',
  `deposit_platform_merchant_id` bigint NOT NULL COMMENT '绑定牛牛免押商户',
  `enabled` tinyint NOT NULL DEFAULT '1' COMMENT '是否启用',
  `is_default` tinyint NOT NULL DEFAULT '0' COMMENT '是否默认账号',
  `last_sync_time` datetime DEFAULT NULL,
  `last_sync_status` varchar(32) DEFAULT NULL,
  `last_sync_error` varchar(500) DEFAULT NULL,
  `token_version` bigint NOT NULL DEFAULT '0' COMMENT '跨实例令牌失效版本',
  `active_username` varchar(100) GENERATED ALWAYS AS (CASE WHEN `delete_status` = 0 THEN `username` ELSE NULL END) STORED,
  `active_merchant_id` bigint GENERATED ALWAYS AS (CASE WHEN `delete_status` = 0 THEN `deposit_platform_merchant_id` ELSE NULL END) STORED,
  `active_default_key` tinyint GENERATED ALWAYS AS (CASE WHEN `delete_status` = 0 AND `enabled` = 1 AND `is_default` = 1 THEN 1 ELSE NULL END) STORED,
  `create_time` datetime DEFAULT CURRENT_TIMESTAMP,
  `create_user` bigint DEFAULT NULL,
  `modify_time` datetime DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
  `modify_user` bigint DEFAULT NULL,
  `delete_status` tinyint DEFAULT '0',
  PRIMARY KEY (`id`),
  KEY `idx_niuniu_config_active` (`delete_status`,`enabled`,`modify_time`),
  UNIQUE KEY `uk_niuniu_account_active_username` (`active_username`),
  UNIQUE KEY `uk_niuniu_account_active_merchant` (`active_merchant_id`),
  UNIQUE KEY `uk_niuniu_account_active_default` (`active_default_key`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='牛牛账号运行时配置';
/*!40101 SET character_set_client = @saved_cs_client */;
/*!40101 SET @saved_cs_client     = @@character_set_client */;
/*!50503 SET character_set_client = utf8mb4 */;
CREATE TABLE `logistics_track` (
  `id` bigint NOT NULL COMMENT '主键',
  `tracking_no` varchar(32) CHARACTER SET utf8mb4 COLLATE utf8mb4_general_ci NOT NULL COMMENT '快递单号',
  `order_id` bigint DEFAULT NULL COMMENT '关联订单ID',
  `company_code` varchar(10) CHARACTER SET utf8mb4 COLLATE utf8mb4_general_ci DEFAULT '' COMMENT '快递公司代码 SF=顺丰',
  `company_name` varchar(32) CHARACTER SET utf8mb4 COLLATE utf8mb4_general_ci DEFAULT '' COMMENT '快递公司名称',
  `scan_time` datetime DEFAULT NULL COMMENT '扫描时间',
  `status` varchar(20) CHARACTER SET utf8mb4 COLLATE utf8mb4_general_ci DEFAULT '' COMMENT '状态 COLLECTED=揽收 IN_TRANSIT=运输中 DELIVERING=派送中 SIGNED=签收 EXCEPTION=异常',
  `location` varchar(200) CHARACTER SET utf8mb4 COLLATE utf8mb4_general_ci DEFAULT '' COMMENT '地点',
  `description` varchar(500) CHARACTER SET utf8mb4 COLLATE utf8mb4_general_ci DEFAULT '' COMMENT '描述',
  `create_time` datetime DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
  `create_user` bigint DEFAULT NULL COMMENT '创建人',
  `modify_time` datetime DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '修改时间',
  `modify_user` bigint DEFAULT NULL COMMENT '修改人',
  `delete_status` tinyint(1) DEFAULT '0' COMMENT '删除标记 0=未删 1=已删',
  PRIMARY KEY (`id`),
  KEY `idx_tracking_no` (`tracking_no`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_general_ci COMMENT='物流轨迹记录';
/*!40101 SET character_set_client = @saved_cs_client */;
/*!40101 SET @saved_cs_client     = @@character_set_client */;
/*!50503 SET character_set_client = utf8mb4 */;
CREATE TABLE `niuniu_order_snapshot` (
  `id` bigint NOT NULL,
  `version` int NOT NULL DEFAULT '0' COMMENT '乐观锁版本号',
  `niuniu_account_id` bigint NOT NULL COMMENT '牛牛账号ID',
  `niuniu_account_name` varchar(100) DEFAULT NULL COMMENT '牛牛账号名称快照',
  `deposit_platform_merchant_id` bigint DEFAULT NULL COMMENT '免押商户快照',
  `deposit_platform_merchant_name` varchar(100) DEFAULT NULL COMMENT '免押商户名称快照',
  `external_id` varchar(64) DEFAULT NULL COMMENT '牛牛订单内部ID',
  `external_user_id` varchar(64) DEFAULT NULL COMMENT '牛牛租客内部ID',
  `external_order_no` varchar(100) NOT NULL COMMENT '牛牛免押订单号',
  `order_title` varchar(200) DEFAULT NULL COMMENT '订单标题',
  `deposit_amount` decimal(12,2) DEFAULT NULL COMMENT '免押金额',
  `total_rent_price` decimal(12,2) DEFAULT NULL COMMENT '租金总额',
  `deducted_amount` decimal(12,2) DEFAULT NULL COMMENT '累计扣款金额',
  `day_num` int DEFAULT NULL COMMENT '租赁天数',
  `rent_start_time` varchar(32) DEFAULT NULL COMMENT '牛牛租期开始时间',
  `rent_end_time` varchar(32) DEFAULT NULL COMMENT '牛牛租期结束时间',
  `external_status` int DEFAULT NULL COMMENT '牛牛订单主状态',
  `completion_state` varchar(32) NOT NULL DEFAULT 'READY' COMMENT 'READY/PROCESSING/UNCERTAIN/COMPLETED',
  `external_order_status` int DEFAULT NULL COMMENT '牛牛订单审核状态',
  `customer_name` varchar(80) DEFAULT NULL COMMENT '客户名称',
  `customer_mobile_masked` varchar(32) DEFAULT NULL COMMENT '脱敏客户手机号',
  `customer_alipay_mobile_masked` varchar(32) DEFAULT NULL COMMENT '脱敏支付宝手机号',
  `customer_id_card_masked` varchar(40) DEFAULT NULL COMMENT '脱敏身份证号',
  `customer_gender` varchar(8) DEFAULT NULL COMMENT '租客性别',
  `customer_mobile` varchar(32) DEFAULT NULL COMMENT '牛牛详情完整手机号',
  `customer_alipay_mobile` varchar(32) DEFAULT NULL COMMENT '牛牛详情完整支付宝手机号',
  `customer_id_card` varchar(40) DEFAULT NULL COMMENT '牛牛详情身份证',
  `receiver_name` varchar(80) DEFAULT NULL COMMENT '收件人',
  `receiver_mobile` varchar(32) DEFAULT NULL COMMENT '收件电话',
  `receiver_address` varchar(500) DEFAULT NULL COMMENT '收货地址',
  `detail_sync_time` datetime DEFAULT NULL COMMENT '详情同步时间',
  `detail_sync_status` varchar(20) DEFAULT NULL COMMENT '详情同步状态',
  `detail_sync_error` varchar(500) DEFAULT NULL COMMENT '详情同步错误摘要',
  `guarantee_start_time` varchar(32) DEFAULT NULL COMMENT '免押开始时间',
  `guarantee_end_time` varchar(32) DEFAULT NULL COMMENT '免押结束时间',
  `elapsed_days` int DEFAULT NULL COMMENT '已过免押天数',
  `paid_status` int DEFAULT NULL COMMENT '支付状态',
  `face_certified_status` int DEFAULT NULL COMMENT '人脸认证状态',
  `trade_type` int DEFAULT NULL COMMENT '交易类型',
  `rental_order_id` bigint DEFAULT NULL COMMENT '关联的DJI租赁订单ID',
  `source_create_time` varchar(32) DEFAULT NULL COMMENT '牛牛订单创建时间',
  `source_pay_time` varchar(32) DEFAULT NULL COMMENT '牛牛订单支付时间',
  `last_sync_time` datetime DEFAULT NULL COMMENT '最后同步时间',
  `shared_risk_flag` tinyint DEFAULT NULL COMMENT '是否存在共租风险',
  `deep_risk_flag` tinyint DEFAULT NULL COMMENT '是否存在深度风控风险',
  `risk_level` varchar(32) DEFAULT NULL COMMENT '最近风险等级',
  `risk_summary` varchar(500) DEFAULT NULL COMMENT '风险摘要',
  `risk_checked_at` datetime DEFAULT NULL COMMENT '风险最后成功检查时间',
  `risk_last_attempt_at` datetime DEFAULT NULL COMMENT '风险最后尝试时间',
  `risk_check_error` varchar(500) DEFAULT NULL COMMENT '风险检查错误',
  `create_time` datetime DEFAULT CURRENT_TIMESTAMP,
  `create_user` bigint DEFAULT NULL,
  `modify_time` datetime DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
  `modify_user` bigint DEFAULT NULL,
  `delete_status` tinyint NOT NULL DEFAULT '0',
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_niuniu_account_order_no` (`niuniu_account_id`,`external_order_no`),
  UNIQUE KEY `uk_niuniu_rental_order_id` (`rental_order_id`),
  KEY `idx_niuniu_status` (`external_status`,`external_order_status`),
  KEY `idx_niuniu_last_sync_time` (`last_sync_time`),
  KEY `idx_niuniu_detail_sync` (`niuniu_account_id`,`detail_sync_time`),
  KEY `idx_niuniu_risk_refresh` (`rental_order_id`,`risk_last_attempt_at`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='牛牛免押订单同步快照';

/*!40101 SET @saved_cs_client     = @@character_set_client */;
/*!50503 SET character_set_client = utf8mb4 */;
CREATE TABLE `niuniu_dashboard_snapshot` (
  `id` bigint NOT NULL,
  `version` int NOT NULL DEFAULT '0' COMMENT '乐观锁版本号',
  `niuniu_account_id` bigint NOT NULL COMMENT '牛牛账号ID',
  `payload_json` longtext DEFAULT NULL COMMENT '牛牛余额响应快照',
  `score` decimal(16,2) DEFAULT NULL COMMENT '免押余额',
  `balance_score` decimal(16,2) DEFAULT NULL COMMENT '账户余额',
  `face_score` decimal(16,2) DEFAULT NULL COMMENT '人脸余额',
  `contract_score` decimal(16,2) DEFAULT NULL COMMENT '合同余额',
  `last_success_time` datetime DEFAULT NULL COMMENT '最近成功读取时间',
  `last_attempt_time` datetime DEFAULT NULL COMMENT '最近尝试读取时间',
  `last_error` varchar(500) DEFAULT NULL COMMENT '最近读取错误摘要',
  `create_time` datetime DEFAULT CURRENT_TIMESTAMP,
  `create_user` bigint DEFAULT NULL,
  `modify_time` datetime DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
  `modify_user` bigint DEFAULT NULL,
  `delete_status` tinyint NOT NULL DEFAULT '0',
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_niuniu_dashboard_snapshot_account` (`niuniu_account_id`),
  KEY `idx_niuniu_dashboard_snapshot_success` (`last_success_time`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='牛牛控制台余额快照';
/*!40101 SET character_set_client = @saved_cs_client */;
/*!40101 SET @saved_cs_client     = @@character_set_client */;
/*!50503 SET character_set_client = utf8mb4 */;
CREATE TABLE `niuniu_qrcode_request` (
  `id` bigint NOT NULL,
  `request_key` varchar(64) NOT NULL COMMENT '客户端幂等请求标识',
  `niuniu_account_id` bigint NOT NULL COMMENT '牛牛账号ID',
  `niuniu_account_name` varchar(100) DEFAULT NULL COMMENT '牛牛账号名称快照',
  `payload_hash` char(64) NOT NULL DEFAULT '' COMMENT '规范化请求参数哈希',
  `status` varchar(32) NOT NULL COMMENT 'PENDING_CONFIRMATION/SUCCEEDED',
  `result_base64` mediumtext COMMENT '生成成功后的二维码',
  `create_time` datetime DEFAULT CURRENT_TIMESTAMP,
  `create_user` bigint DEFAULT NULL,
  `modify_time` datetime DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
  `modify_user` bigint DEFAULT NULL,
  `delete_status` tinyint NOT NULL DEFAULT '0',
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_niuniu_qrcode_account_request_key` (`niuniu_account_id`,`request_key`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='牛牛免押码生成请求幂等记录';
/*!40101 SET character_set_client = @saved_cs_client */;
/*!40101 SET @saved_cs_client     = @@character_set_client */;
/*!50503 SET character_set_client = utf8mb4 */;
CREATE TABLE `platform` (
  `id` bigint NOT NULL AUTO_INCREMENT,
  `name` varchar(50) NOT NULL,
  `code` varchar(20) NOT NULL,
  `fee_rate` decimal(10,4) DEFAULT NULL,
  `remark` varchar(255) DEFAULT NULL,
  `create_time` datetime DEFAULT NULL,
  `create_user` bigint DEFAULT NULL,
  `modify_time` datetime DEFAULT NULL,
  `modify_user` bigint DEFAULT NULL,
  `delete_status` tinyint DEFAULT '0',
  `is_default` tinyint(1) DEFAULT '0' COMMENT '是否默认平台（1=默认）',
  `sort_order` int NOT NULL DEFAULT '0' COMMENT '父平台展示顺序，数值越小越靠前',
  PRIMARY KEY (`id`)
) ENGINE=InnoDB  DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;
/*!40101 SET character_set_client = @saved_cs_client */;
/*!40101 SET @saved_cs_client     = @@character_set_client */;
/*!50503 SET character_set_client = utf8mb4 */;
CREATE TABLE `profit_share_group` (
  `id` bigint NOT NULL,
  `name` varchar(100) NOT NULL COMMENT '组名称',
  `status` int NOT NULL DEFAULT '1' COMMENT '状态：0-禁用，1-启用',
  `remark` varchar(500) DEFAULT NULL COMMENT '备注',
  `create_time` datetime DEFAULT CURRENT_TIMESTAMP,
  `create_user` bigint DEFAULT NULL,
  `modify_time` datetime DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
  `modify_user` bigint DEFAULT NULL,
  `delete_status` tinyint NOT NULL DEFAULT '0' COMMENT '0-正常，1-删除',
  PRIMARY KEY (`id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='分账组';
/*!40101 SET character_set_client = @saved_cs_client */;
/*!40101 SET @saved_cs_client     = @@character_set_client */;
/*!50503 SET character_set_client = utf8mb4 */;
CREATE TABLE `profit_share_log` (
  `id` bigint NOT NULL,
  `group_id` bigint DEFAULT NULL COMMENT '分账组ID',
  `group_name` varchar(100) DEFAULT NULL COMMENT '分账组名称',
  `action` varchar(30) NOT NULL COMMENT '操作类型: CREATE_GROUP/UPDATE_GROUP/DELETE_GROUP/SAVE_MEMBERS/CALCULATE',
  `month` varchar(7) DEFAULT NULL COMMENT '月份（计算时使用）',
  `detail` text COMMENT '详情（JSON）',
  `operator_name` varchar(50) DEFAULT NULL COMMENT '操作人名称',
  `create_time` datetime DEFAULT CURRENT_TIMESTAMP,
  `create_user` bigint DEFAULT NULL,
  `modify_time` datetime DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
  `modify_user` bigint DEFAULT NULL,
  `delete_status` tinyint NOT NULL DEFAULT '0' COMMENT '0-正常，1-删除',
  PRIMARY KEY (`id`),
  KEY `idx_group_id` (`group_id`),
  KEY `idx_create_time` (`create_time`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='分账操作日志';
/*!40101 SET character_set_client = @saved_cs_client */;
/*!40101 SET @saved_cs_client     = @@character_set_client */;
/*!50503 SET character_set_client = utf8mb4 */;
CREATE TABLE `profit_share_member` (
  `id` bigint NOT NULL,
  `group_id` bigint NOT NULL COMMENT '分账组ID',
  `user_id` bigint NOT NULL COMMENT '用户ID',
  `user_name` varchar(50) DEFAULT NULL COMMENT '用户名称',
  `cost_ratio` decimal(4,2) NOT NULL COMMENT '成本分账比例（所有成员之和=1）',
  `profit_ratio` decimal(4,2) NOT NULL COMMENT '利润分账比例（所有成员之和=1）',
  `create_time` datetime DEFAULT CURRENT_TIMESTAMP,
  `create_user` bigint DEFAULT NULL,
  `modify_time` datetime DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
  `modify_user` bigint DEFAULT NULL,
  `delete_status` tinyint NOT NULL DEFAULT '0' COMMENT '0-正常，1-删除',
  PRIMARY KEY (`id`),
  KEY `idx_group_id` (`group_id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='分账组成员';
/*!40101 SET character_set_client = @saved_cs_client */;
/*!40101 SET @saved_cs_client     = @@character_set_client */;
/*!50503 SET character_set_client = utf8mb4 */;
CREATE TABLE `profit_share_settlement` (
  `id` bigint NOT NULL,
  `group_id` bigint NOT NULL COMMENT '分账组ID',
  `month` varchar(7) NOT NULL COMMENT '统计月份 YYYY-MM',
  `status` varchar(20) NOT NULL DEFAULT 'UNSETTLED' COMMENT 'SETTLED=已结算, UNSETTLED=未结算',
  `settle_time` datetime DEFAULT NULL COMMENT '结算时间',
  `result_data` json DEFAULT NULL COMMENT '结算结果快照（JSON格式）',
  `create_time` datetime DEFAULT CURRENT_TIMESTAMP,
  `create_user` bigint DEFAULT NULL,
  `modify_time` datetime DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
  `modify_user` bigint DEFAULT NULL,
  `delete_status` tinyint NOT NULL DEFAULT '0' COMMENT '0-正常，1-删除',
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_group_month` (`group_id`,`month`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='分账结算状态';
/*!40101 SET character_set_client = @saved_cs_client */;
/*!40101 SET @saved_cs_client     = @@character_set_client */;
/*!50503 SET character_set_client = utf8mb4 */;
CREATE TABLE `promoter` (
  `id` bigint NOT NULL,
  `name` varchar(50) NOT NULL COMMENT '推广员姓名',
  `phone` varchar(20) DEFAULT NULL COMMENT '手机号',
  `code` varchar(50) DEFAULT NULL COMMENT '推广编号',
  `markup_rate` decimal(10,4) DEFAULT '0.0000' COMMENT '涨价比例（小数，如 0.20=涨20%）',
  `commission_rate` decimal(10,4) DEFAULT '0.0000' COMMENT '佣金比例（小数，如 0.10=抽10%）',
  `status` tinyint DEFAULT '1' COMMENT '状态（1=启用，0=停用）',
  `remark` varchar(255) DEFAULT NULL COMMENT '备注',
  `create_time` datetime DEFAULT NULL,
  `create_user` bigint DEFAULT NULL,
  `modify_time` datetime DEFAULT NULL,
  `modify_user` bigint DEFAULT NULL,
  `delete_status` tinyint DEFAULT '0',
  `query_password` varchar(100) DEFAULT NULL COMMENT '查询密码（公开页面查询时需验证）',
  PRIMARY KEY (`id`),
  KEY `idx_code` (`code`,`delete_status`),
  KEY `idx_phone` (`phone`,`delete_status`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='推广员';
/*!40101 SET character_set_client = @saved_cs_client */;
/*!40101 SET @saved_cs_client     = @@character_set_client */;
/*!50503 SET character_set_client = utf8mb4 */;
CREATE TABLE `rental_order` (
  `id` bigint NOT NULL AUTO_INCREMENT,
  `order_no` varchar(50) NOT NULL COMMENT '订单号',
  `equipment_id` bigint DEFAULT NULL COMMENT '设备ID；未匹配的历史设备允许为空',
  `equipment_sn` varchar(100) DEFAULT NULL COMMENT '设备序列号',
  `equipment_name` varchar(100) DEFAULT NULL COMMENT '设备名称',
  `cover_image_url` varchar(500) DEFAULT NULL COMMENT '商品封面图（闲鱼同步订单自带）',
  `customer_name` varchar(50) NOT NULL COMMENT '客户姓名',
  `user_nickname` varchar(100) DEFAULT NULL COMMENT '用户昵称快照',
  `customer_mobile` varchar(20) NOT NULL COMMENT '客户电话',
  `customer_id_card` varchar(20) DEFAULT NULL COMMENT '客户身份证',
  `customer_address` varchar(300) DEFAULT NULL COMMENT '客户收货地址',
  `start_date` date NOT NULL COMMENT '租赁开始日期',
  `end_date` date NOT NULL COMMENT '租赁结束日期',
  `rental_days` int DEFAULT NULL COMMENT '租赁天数',
  `daily_price` decimal(10,2) DEFAULT NULL COMMENT '日租金价格',
  `send_cost` decimal(10,2) DEFAULT NULL COMMENT '寄件成本',
  `total_rental_fee` decimal(10,2) DEFAULT NULL COMMENT '租赁总金额',
  `deposit_type` varchar(20) DEFAULT NULL COMMENT '押金方式：CASH现金/FREE免押（已弃用）',
  `deposit_amount` decimal(10,2) DEFAULT NULL COMMENT '押金金额',
  `deposit_status` varchar(20) DEFAULT 'PENDING' COMMENT '押金状态：PENDING待付/PAID已付/RETURNED已退/DEDUCTED扣除',
  `niuniu_deposit_no` varchar(100) DEFAULT NULL COMMENT '牛牛免押号',
  `niuniu_account_id` bigint DEFAULT NULL COMMENT '牛牛账号快照',
  `niuniu_account_name` varchar(100) DEFAULT NULL COMMENT '牛牛账号名称快照',
  `niuniu_snapshot_id` bigint DEFAULT NULL COMMENT '牛牛订单快照权威引用',
  `logistics_company_id` bigint DEFAULT NULL COMMENT '快递公司ID',
  `logistics_company_name` varchar(50) DEFAULT NULL COMMENT '快递公司名称',
  `tracking_no_send` varchar(100) DEFAULT NULL COMMENT '发货快递单号',
  `tracking_no_return` varchar(100) DEFAULT NULL COMMENT '退货快递单号',
  `send_time` datetime DEFAULT NULL COMMENT '发货时间',
  `return_time` datetime DEFAULT NULL COMMENT '退货时间',
  `send_estimate_days` int DEFAULT NULL COMMENT '发货时效(天)',
  `return_estimate_days` int DEFAULT NULL COMMENT '退货时效(天)',
  `pickup_method` varchar(16) NOT NULL DEFAULT 'EXPRESS' COMMENT '履约方式：EXPRESS-邮寄，SELF-自提',
  CONSTRAINT chk_rental_order_pickup_method CHECK (pickup_method IN ('EXPRESS', 'SELF')),
  `status` varchar(20) DEFAULT 'PENDING' COMMENT '订单状态：PENDING待确认/CONFIRMED已确认/SENT已发货/DELIVERED已送达/RETURNING退货中/COMPLETED已完成/CANCELLED已取消',
  `remark` varchar(500) DEFAULT NULL COMMENT '备注',
  `idempotency_key` varchar(128) DEFAULT NULL COMMENT '公开下单幂等键',
  `idempotency_payload_hash` char(64) DEFAULT NULL COMMENT '公开下单载荷SHA-256',
  `order_profit` decimal(10,2) DEFAULT NULL COMMENT '本单利润',
  `niuniu_cost` decimal(10,2) DEFAULT '0.00' COMMENT '免押码服务费',
  `cash_cost` decimal(10,2) DEFAULT '0.00' COMMENT '软件服务费（闲鱼）',
  `send_voucher` text COMMENT '发货凭证JSON',
  `receive_voucher` text COMMENT '收货凭证JSON',
  `extra_files` text COMMENT '额外信息JSON',
  `create_time` datetime DEFAULT CURRENT_TIMESTAMP,
  `create_user` bigint DEFAULT NULL,
  `modify_time` datetime DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
  `modify_user` bigint DEFAULT NULL,
  `delete_status` tinyint DEFAULT '0',
  `active_order_no` varchar(64) GENERATED ALWAYS AS (CASE WHEN `delete_status` = 0 THEN `order_no` ELSE NULL END) STORED COMMENT '仅有效租赁订单参与唯一约束的订单号',
  `platform_id` bigint DEFAULT NULL COMMENT '运营平台ID',
  `platform_name` varchar(50) DEFAULT NULL COMMENT '运营平台名称',
  `platform_merchant_id` bigint DEFAULT NULL COMMENT '运营商户ID',
  `platform_merchant_name` varchar(100) DEFAULT NULL COMMENT '运营商户名称快照',
  `platform_fee_rate` decimal(10,4) DEFAULT NULL COMMENT '运营平台手续费率（冗余，下单时的费率）',
  `deposit_platform_id` bigint DEFAULT NULL COMMENT '免押平台ID',
  `deposit_platform_name` varchar(50) DEFAULT NULL COMMENT '免押平台名称',
  `deposit_platform_merchant_id` bigint DEFAULT NULL COMMENT '免押商户ID',
  `deposit_platform_merchant_name` varchar(100) DEFAULT NULL COMMENT '免押商户名称快照',
  `deposit_fee_rate` decimal(10,4) DEFAULT NULL COMMENT '免押手续费率（冗余，下单时的费率）',
  `deposit_fixed_fee` decimal(12,3) NOT NULL DEFAULT '0.000' COMMENT '每张订单固定免押费用快照（元）',
  `income_user_id` bigint DEFAULT NULL COMMENT '此单收入归属用户ID',
  `express_user_id` bigint DEFAULT NULL COMMENT '快递支出归属用户ID',
  `software_fee_user_id` bigint DEFAULT NULL COMMENT '软件服务费归属用户ID',
  `deposit_fee_user_id` bigint DEFAULT NULL COMMENT '押金服务费归属用户ID',
  `promoter_id` bigint DEFAULT NULL COMMENT '推广员ID',
  `promoter_name` varchar(50) DEFAULT NULL COMMENT '推广员姓名',
  `promoter_markup_rate` decimal(10,4) DEFAULT NULL COMMENT '涨价比例（下单时）',
  `promoter_commission_rate` decimal(10,4) DEFAULT NULL COMMENT '佣金比例（下单时）',
  `promoter_commission` decimal(10,2) DEFAULT NULL COMMENT '推广员佣金金额',
  `promoter_commission_user_id` bigint DEFAULT NULL COMMENT '推广佣金归属用户ID',
  `history_source_site` varchar(64) DEFAULT NULL,
  `history_source_table` varchar(64) DEFAULT NULL,
  `history_source_id` varchar(128) DEFAULT NULL,
  `history_import_batch_id` varchar(64) DEFAULT NULL,
  `history_source_hash` char(64) DEFAULT NULL,
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_rental_order_active_order_no` (`active_order_no`),
  UNIQUE KEY `uk_rental_order_idempotency_key` (`idempotency_key`),
  UNIQUE KEY `uk_legacy_history_source` (`history_source_site`,`history_source_table`,`history_source_id`)
) ENGINE=InnoDB  DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;
/*!40101 SET character_set_client = @saved_cs_client */;
/*!40101 SET @saved_cs_client     = @@character_set_client */;
/*!50503 SET character_set_client = utf8mb4 */;
CREATE TABLE `sys_authority` (
  `id` bigint NOT NULL AUTO_INCREMENT,
  `name` varchar(50) NOT NULL,
  `path` varchar(100) DEFAULT NULL,
  `permission` varchar(100) DEFAULT NULL,
  `icon` varchar(50) DEFAULT NULL,
  `type` int DEFAULT '1',
  `parent_id` bigint DEFAULT '0',
  `sort` int DEFAULT '0',
  `status` tinyint DEFAULT '1',
  `create_time` datetime DEFAULT CURRENT_TIMESTAMP,
  `create_user` bigint DEFAULT NULL,
  `modify_time` datetime DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
  `modify_user` bigint DEFAULT NULL,
  `delete_status` tinyint DEFAULT '0',
  PRIMARY KEY (`id`)
) ENGINE=InnoDB  DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;
/*!40101 SET character_set_client = @saved_cs_client */;
/*!40101 SET @saved_cs_client     = @@character_set_client */;
/*!50503 SET character_set_client = utf8mb4 */;
CREATE TABLE `sys_role` (
  `id` bigint NOT NULL,
  `name` varchar(50) NOT NULL,
  `code` varchar(50) NOT NULL,
  `description` varchar(255) DEFAULT NULL,
  `sort` int DEFAULT '0',
  `status` tinyint DEFAULT '1',
  `create_time` datetime DEFAULT CURRENT_TIMESTAMP,
  `create_user` bigint DEFAULT NULL,
  `modify_time` datetime DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
  `modify_user` bigint DEFAULT NULL,
  `delete_status` tinyint DEFAULT '0',
  PRIMARY KEY (`id`),
  UNIQUE KEY `code` (`code`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;
/*!40101 SET character_set_client = @saved_cs_client */;
/*!40101 SET @saved_cs_client     = @@character_set_client */;
/*!50503 SET character_set_client = utf8mb4 */;
CREATE TABLE `sys_role_authority` (
  `id` bigint NOT NULL AUTO_INCREMENT,
  `role_id` bigint NOT NULL,
  `authority_id` bigint NOT NULL,
  `create_time` datetime DEFAULT CURRENT_TIMESTAMP,
  `create_user` bigint DEFAULT NULL,
  `modify_time` datetime DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
  `modify_user` bigint DEFAULT NULL,
  `delete_status` tinyint NOT NULL DEFAULT '0' COMMENT '0-正常，1-删除',
  PRIMARY KEY (`id`)
) ENGINE=InnoDB  DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;
/*!40101 SET character_set_client = @saved_cs_client */;
/*!40101 SET @saved_cs_client     = @@character_set_client */;
/*!50503 SET character_set_client = utf8mb4 */;
CREATE TABLE `sys_user` (
  `id` bigint NOT NULL,
  `username` varchar(50) NOT NULL,
  `password` varchar(100) NOT NULL,
  `name` varchar(50) DEFAULT NULL,
  `sex` int DEFAULT NULL,
  `mobile` varchar(20) DEFAULT NULL,
  `email` varchar(100) DEFAULT NULL,
  `avatar` varchar(255) DEFAULT NULL,
  `status` tinyint DEFAULT '1',
  `create_time` datetime DEFAULT CURRENT_TIMESTAMP,
  `create_user` bigint DEFAULT NULL,
  `modify_time` datetime DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
  `modify_user` bigint DEFAULT NULL,
  `delete_status` tinyint DEFAULT '0',
  PRIMARY KEY (`id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;
/*!40101 SET character_set_client = @saved_cs_client */;
/*!40101 SET @saved_cs_client     = @@character_set_client */;
/*!50503 SET character_set_client = utf8mb4 */;
CREATE TABLE `sys_user_role` (
  `id` bigint NOT NULL,
  `user_id` bigint NOT NULL,
  `role_id` bigint NOT NULL,
  `create_time` datetime DEFAULT CURRENT_TIMESTAMP,
  `create_user` bigint DEFAULT NULL,
  `modify_time` datetime DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
  `modify_user` bigint DEFAULT NULL,
  `delete_status` tinyint NOT NULL DEFAULT '0' COMMENT '0-正常，1-删除',
  PRIMARY KEY (`id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;
/*!40101 SET character_set_client = @saved_cs_client */;
/*!40101 SET @saved_cs_client     = @@character_set_client */;
/*!50503 SET character_set_client = utf8mb4 */;
CREATE TABLE `xgj_region` (
  `prov_id` int NOT NULL COMMENT '省份ID',
  `prov_name` varchar(50) NOT NULL COMMENT '省份名称',
  `city_id` int NOT NULL COMMENT '城市ID',
  `city_name` varchar(50) NOT NULL COMMENT '城市名称',
  `area_id` int NOT NULL COMMENT '区县ID',
  `area_name` varchar(50) NOT NULL COMMENT '区县名称',
  PRIMARY KEY (`area_id`),
  KEY `idx_prov_id` (`prov_id`),
  KEY `idx_city_id` (`city_id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='全国区域数据';
/*!40101 SET character_set_client = @saved_cs_client */;
/*!40103 SET TIME_ZONE=@OLD_TIME_ZONE */;

/*!40101 SET SQL_MODE=@OLD_SQL_MODE */;
/*!40014 SET FOREIGN_KEY_CHECKS=@OLD_FOREIGN_KEY_CHECKS */;
/*!40014 SET UNIQUE_CHECKS=@OLD_UNIQUE_CHECKS */;
/*!40101 SET CHARACTER_SET_CLIENT=@OLD_CHARACTER_SET_CLIENT */;
/*!40101 SET CHARACTER_SET_RESULTS=@OLD_CHARACTER_SET_RESULTS */;
/*!40101 SET COLLATION_CONNECTION=@OLD_COLLATION_CONNECTION */;
/*!40111 SET SQL_NOTES=@OLD_SQL_NOTES */;

CREATE TABLE `platform_merchant` (
  `id` bigint NOT NULL, `platform_id` bigint NOT NULL, `name` varchar(100) NOT NULL,
  `shop_avatar_url` varchar(500) DEFAULT NULL COMMENT '店铺头像URL，由闲鱼卖家Cookie身份检测刷新',
  `fee_rate` decimal(10,4) NOT NULL DEFAULT 0, `remark` varchar(255) DEFAULT NULL,
  `owner_user_id` bigint NOT NULL, `is_default` tinyint(1) NOT NULL DEFAULT 0,
  `create_time` datetime DEFAULT CURRENT_TIMESTAMP, `create_user` bigint DEFAULT NULL,
  `modify_time` datetime DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP, `modify_user` bigint DEFAULT NULL,
  `delete_status` tinyint(1) NOT NULL DEFAULT 0,
  `default_slot` tinyint GENERATED ALWAYS AS (CASE WHEN `is_default`=1 AND `delete_status`=0 THEN 1 ELSE NULL END) STORED,
  PRIMARY KEY (`id`), UNIQUE KEY `uk_platform_merchant_name` (`platform_id`,`name`,`delete_status`),
  UNIQUE KEY `uk_platform_merchant_global_default` (`default_slot`), KEY `idx_platform_merchant_owner` (`owner_user_id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;
CREATE TABLE `deposit_platform_merchant` (
  `id` bigint NOT NULL, `deposit_platform_id` bigint NOT NULL, `name` varchar(100) NOT NULL,
  `fee_rate` decimal(10,4) NOT NULL DEFAULT 0, `remark` varchar(255) DEFAULT NULL,
  `owner_user_id` bigint NOT NULL, `is_default` tinyint(1) NOT NULL DEFAULT 0,
  `create_time` datetime DEFAULT CURRENT_TIMESTAMP, `create_user` bigint DEFAULT NULL,
  `modify_time` datetime DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP, `modify_user` bigint DEFAULT NULL,
  `delete_status` tinyint(1) NOT NULL DEFAULT 0,
  `default_slot` tinyint GENERATED ALWAYS AS (CASE WHEN `is_default`=1 AND `delete_status`=0 THEN 1 ELSE NULL END) STORED,
  PRIMARY KEY (`id`), UNIQUE KEY `uk_deposit_merchant_name` (`deposit_platform_id`,`name`,`delete_status`),
  UNIQUE KEY `uk_deposit_merchant_global_default` (`default_slot`), KEY `idx_deposit_merchant_owner` (`owner_user_id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

CREATE TABLE IF NOT EXISTS `source_account_merchant_mapping` (
  `source_type` varchar(32) NOT NULL,
  `account_id` bigint NOT NULL,
  `platform_merchant_id` bigint NOT NULL,
  `confirmed_at` datetime NOT NULL DEFAULT CURRENT_TIMESTAMP,
  PRIMARY KEY (`source_type`,`account_id`),
  KEY `idx_source_account_mapping_merchant` (`platform_merchant_id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='来源账号未匹配商户人工确认映射';

SET NAMES utf8mb4;
SET NAMES utf8mb4;



INSERT INTO `sys_authority` VALUES (3,'用户列表','/user/list','','',1,110,1,1,'2026-05-23 01:11:21',NULL,'2026-05-24 00:54:00',1,1),(5,'角色列表','/role/list','','',1,120,1,1,'2026-05-23 01:11:21',NULL,'2026-05-24 00:54:00',NULL,1),(7,'权限列表','/authority/list','authority:list','',1,130,1,1,'2026-05-23 01:11:21',NULL,'2026-05-24 00:54:00',NULL,1),(100,'工作台','/console','dashboard','Monitor',1,0,1,1,'2026-05-23 01:11:21',NULL,'2026-05-23 01:11:21',1,0),(110,'用户管理','/user','user','User',1,0,2,1,'2026-05-23 01:11:21',NULL,'2026-05-23 01:11:21',1,0),(120,'角色管理','/role','role','UserFilled',1,0,11,1,'2026-05-23 01:11:21',NULL,'2026-05-23 01:11:21',NULL,0),(130,'权限管理','/authority','authority','Lock',1,0,12,1,'2026-05-23 01:11:21',NULL,'2026-05-24 00:19:32',NULL,0),(140,'设备管理','/equipment/list','equipment','Box',1,0,3,1,'2026-05-23 01:11:21',NULL,'2026-05-23 01:11:21',NULL,0),(150,'分类管理','/category/list','category','Grid',1,0,4,1,'2026-05-23 01:11:21',NULL,'2026-05-23 01:11:21',NULL,0),(160,'快递公司','/logistics/list','logistics-company','Van',1,0,5,1,'2026-05-23 01:11:21',NULL,'2026-05-23 01:11:21',NULL,0),(170,'租赁订单','/order/list','rental-order','List',1,0,6,1,'2026-05-23 01:11:21',NULL,'2026-05-23 01:11:21',NULL,0),(180,'资金流水','/cash-flow/list','cash-flow','Money',1,0,7,1,'2026-05-23 01:11:21',NULL,'2026-05-23 01:11:21',NULL,0),(190,'物流追踪','/logistics-track/list','logistics-track','Van',1,0,8,1,'2026-05-23 01:11:21',NULL,'2026-05-23 01:11:21',NULL,0),(200,'分成管理','/profit-share/list','profit-share','DataLine',1,0,9,1,'2026-05-23 01:11:21',NULL,'2026-05-23 01:11:21',NULL,0),(210,'操作日志','/audit-log','audit-log','Document',1,0,10,1,'2026-05-23 01:11:21',NULL,'2026-05-23 01:11:21',1,0),(220,'排期管理','/rental-schedule/list','rental-schedule','Calendar',1,0,13,1,'2026-05-23 01:11:21',NULL,'2026-05-24 00:19:32',1,0),(230,'文件管理',NULL,'oss','FolderOpened',1,0,14,1,'2026-05-23 01:11:21',NULL,'2026-05-23 01:11:21',1,0),(260,'查看工作台',NULL,'dashboard:list',NULL,2,100,1,1,'2026-05-23 01:11:21',NULL,'2026-05-23 01:11:21',1,0),(261,'分配用户角色',NULL,'user:assignRoles',NULL,2,110,10,1,'2026-05-23 01:11:21',NULL,'2026-05-23 01:11:21',1,0),(262,'分页查询用户',NULL,'user:list',NULL,2,110,1,1,'2026-05-23 01:11:21',NULL,'2026-05-23 01:11:21',1,0),(263,'新增用户',NULL,'user:create',NULL,2,110,2,1,'2026-05-23 01:11:21',NULL,'2026-05-23 01:11:21',1,0),(264,'修改用户',NULL,'user:update',NULL,2,110,3,1,'2026-05-23 01:11:21',NULL,'2026-05-23 01:11:21',1,0),(265,'删除用户',NULL,'user:delete',NULL,2,110,4,1,'2026-05-23 01:11:21',NULL,'2026-05-23 01:11:21',1,0),(266,'查询用户详情',NULL,'user:query',NULL,2,110,5,1,'2026-05-23 01:11:21',NULL,'2026-05-23 01:11:21',1,0),(267,'分配角色权限',NULL,'role:assignAuthorities',NULL,2,120,10,1,'2026-05-23 01:11:21',NULL,'2026-05-23 01:11:21',NULL,0),(268,'查询角色列表',NULL,'role:list',NULL,2,120,1,1,'2026-05-23 01:11:21',NULL,'2026-05-23 01:11:21',NULL,0),(269,'新增角色',NULL,'role:create',NULL,2,120,2,1,'2026-05-23 01:11:21',NULL,'2026-05-23 01:11:21',NULL,0),(270,'修改角色',NULL,'role:update',NULL,2,120,3,1,'2026-05-23 01:11:21',NULL,'2026-05-23 01:11:21',NULL,0),(271,'删除角色',NULL,'role:delete',NULL,2,120,4,1,'2026-05-23 01:11:22',NULL,'2026-05-23 01:11:22',NULL,0),(272,'查询角色详情',NULL,'role:query',NULL,2,120,5,1,'2026-05-23 01:11:22',NULL,'2026-05-23 01:11:22',NULL,0),(273,'查询权限树',NULL,'authority:list',NULL,2,130,1,1,'2026-05-23 01:11:22',NULL,'2026-05-23 19:05:07',NULL,1),(274,'新增权限',NULL,'authority:create',NULL,2,130,2,1,'2026-05-23 01:11:22',NULL,'2026-05-23 01:11:22',NULL,0),(275,'修改权限',NULL,'authority:update',NULL,2,130,3,1,'2026-05-23 01:11:22',NULL,'2026-05-23 01:11:22',NULL,0),(276,'删除权限',NULL,'authority:delete',NULL,2,130,4,1,'2026-05-23 01:11:22',NULL,'2026-05-23 01:11:22',NULL,0),(277,'查询设备列表',NULL,'equipment:list',NULL,2,140,1,1,'2026-05-23 01:11:22',NULL,'2026-05-23 01:11:22',1,0),(278,'新增设备',NULL,'equipment:create',NULL,2,140,2,1,'2026-05-23 01:11:22',NULL,'2026-05-23 01:11:22',NULL,0),(279,'修改设备',NULL,'equipment:update',NULL,2,140,3,1,'2026-05-23 01:11:22',NULL,'2026-05-23 01:11:22',NULL,0),(280,'删除设备',NULL,'equipment:delete',NULL,2,140,4,1,'2026-05-23 01:11:22',NULL,'2026-05-23 01:11:22',NULL,0),(281,'查询设备详情',NULL,'equipment:query',NULL,2,140,5,1,'2026-05-23 01:11:22',NULL,'2026-05-23 01:11:22',NULL,0),(282,'查询分类列表',NULL,'category:list',NULL,2,150,1,1,'2026-05-23 01:11:22',NULL,'2026-05-23 01:11:22',1,0),(283,'新增分类',NULL,'category:create',NULL,2,150,2,1,'2026-05-23 01:11:22',NULL,'2026-05-23 01:11:22',NULL,0),(284,'修改分类',NULL,'category:update',NULL,2,150,3,1,'2026-05-23 01:11:22',NULL,'2026-05-23 01:11:22',NULL,0),(285,'删除分类',NULL,'category:delete',NULL,2,150,4,1,'2026-05-23 01:11:22',NULL,'2026-05-23 01:11:22',NULL,0),(286,'查询分类详情',NULL,'category:query',NULL,2,150,5,1,'2026-05-23 01:11:22',NULL,'2026-05-23 01:11:22',NULL,0),(287,'查询物流公司',NULL,'logistics-company:list',NULL,2,160,1,1,'2026-05-23 01:11:22',NULL,'2026-05-23 01:11:22',1,0),(288,'新增物流公司',NULL,'logistics-company:create',NULL,2,160,2,1,'2026-05-23 01:11:22',NULL,'2026-05-23 01:11:22',NULL,0),(289,'修改物流公司',NULL,'logistics-company:update',NULL,2,160,3,1,'2026-05-23 01:11:22',NULL,'2026-05-23 01:11:22',NULL,0),(290,'删除物流公司',NULL,'logistics-company:delete',NULL,2,160,4,1,'2026-05-23 01:11:23',NULL,'2026-05-23 01:11:23',NULL,0),(291,'查询物流公司详情',NULL,'logistics-company:query',NULL,2,160,5,1,'2026-05-23 01:11:23',NULL,'2026-05-23 01:11:23',NULL,0),(292,'新增订单',NULL,'rental-order:create',NULL,2,170,1,1,'2026-05-23 01:11:23',NULL,'2026-05-23 01:11:23',NULL,0),(293,'修改订单',NULL,'rental-order:update',NULL,2,170,2,1,'2026-05-23 01:11:23',NULL,'2026-05-23 01:11:23',NULL,0),(294,'删除订单',NULL,'rental-order:delete',NULL,2,170,3,1,'2026-05-23 01:11:23',NULL,'2026-05-23 01:11:23',NULL,0),(295,'查询租赁订单列表',NULL,'rental-order:list',NULL,2,170,4,1,'2026-05-23 01:11:23',NULL,'2026-05-23 01:11:23',1,0),(297,'查询订单详情',NULL,'rental-order:query',NULL,2,170,5,1,'2026-05-23 01:11:23',NULL,'2026-05-23 01:11:23',NULL,0),(298,'查询资金列表',NULL,'cash-flow:list',NULL,2,180,1,1,'2026-05-23 01:11:23',NULL,'2026-05-23 01:11:23',1,0),(299,'新增资金',NULL,'cash-flow:create',NULL,2,180,2,1,'2026-05-23 01:11:23',NULL,'2026-05-23 01:11:23',NULL,0),(300,'修改资金',NULL,'cash-flow:update',NULL,2,180,3,1,'2026-05-23 01:11:23',NULL,'2026-05-23 01:11:23',NULL,0),(301,'删除资金',NULL,'cash-flow:delete',NULL,2,180,4,1,'2026-05-23 01:11:23',NULL,'2026-05-23 01:11:23',NULL,0),(302,'查询资金详情',NULL,'cash-flow:query',NULL,2,180,5,1,'2026-05-23 01:11:23',NULL,'2026-05-23 01:11:23',NULL,0),(303,'查询轨迹列表',NULL,'logistics-track:list',NULL,2,190,1,1,'2026-05-23 01:11:23',NULL,'2026-05-23 01:11:23',NULL,0),(304,'新增轨迹',NULL,'logistics-track:create',NULL,2,190,2,1,'2026-05-23 01:11:23',NULL,'2026-05-23 01:11:23',NULL,0),(305,'删除轨迹',NULL,'logistics-track:delete',NULL,2,190,3,1,'2026-05-23 01:11:23',NULL,'2026-05-23 01:11:23',NULL,0),(306,'查询分账组',NULL,'profit-share:list',NULL,2,200,1,1,'2026-05-23 01:11:23',NULL,'2026-05-23 01:11:23',1,0),(307,'新增分账组',NULL,'profit-share:create',NULL,2,200,2,1,'2026-05-23 01:11:23',NULL,'2026-05-23 01:11:23',NULL,0),(308,'修改分账组',NULL,'profit-share:update',NULL,2,200,3,1,'2026-05-23 01:11:23',NULL,'2026-05-23 01:11:23',NULL,0),(309,'删除分账组',NULL,'profit-share:delete',NULL,2,200,4,1,'2026-05-23 01:11:24',NULL,'2026-05-23 01:11:24',NULL,0),(310,'分账计算',NULL,'profit-share:calculate',NULL,2,200,5,1,'2026-05-23 01:11:24',NULL,'2026-05-23 01:11:24',1,0),(311,'结算确认',NULL,'profit-share:settle',NULL,2,200,6,1,'2026-05-23 01:11:24',NULL,'2026-05-23 01:11:24',NULL,0),(312,'查询日志列表',NULL,'audit-log:list',NULL,2,210,1,1,'2026-05-23 01:11:24',NULL,'2026-05-23 01:11:24',1,0),(313,'查询排期列表',NULL,'rental-schedule:list',NULL,2,220,1,1,'2026-05-23 01:11:24',NULL,'2026-05-24 00:45:37',1,1),(314,'新增排期',NULL,'rental-schedule:create',NULL,2,220,2,1,'2026-05-23 01:11:24',NULL,'2026-05-24 00:45:37',1,1),(315,'修改排期',NULL,'rental-schedule:update',NULL,2,220,3,1,'2026-05-23 01:11:24',NULL,'2026-05-24 00:45:37',1,1),(316,'删除排期',NULL,'rental-schedule:delete',NULL,2,220,4,1,'2026-05-23 01:11:24',NULL,'2026-05-24 00:45:37',1,1),(317,'查询文件列表',NULL,'oss:list',NULL,2,230,1,1,'2026-05-23 01:11:24',NULL,'2026-05-23 19:05:07',NULL,1),(318,'上传文件',NULL,'oss:upload',NULL,2,230,2,1,'2026-05-23 01:11:24',NULL,'2026-05-24 00:21:48',NULL,1),(319,'删除文件',NULL,'oss:delete',NULL,2,230,3,1,'2026-05-23 01:11:24',NULL,'2026-05-24 00:21:48',NULL,1),(320,'保存分账成员',NULL,'profit-share:saveMembers',NULL,2,200,7,1,'2026-05-23 01:41:26',NULL,'2026-05-23 01:41:26',NULL,0),(321,'更新快递信息','','rental-order:express','',2,170,6,1,'2026-05-24 00:18:57',NULL,'2026-05-24 00:21:48',NULL,1),(322,'闲鱼管理','/xianyu/order/list','xianyu','el-icon-shopping-cart-2',1,0,15,1,'2026-05-24 00:19:32',NULL,'2026-05-24 00:19:32',NULL,0),(323,'地区管理','/region/index','region','el-icon-location',1,0,16,1,'2026-05-24 00:19:32',NULL,'2026-05-24 00:19:32',NULL,0),(324,'查询权限详情','','authority:query','',2,130,5,1,'2026-05-24 00:19:36',NULL,'2026-05-24 00:19:36',NULL,0),(325,'查询列表','','region:list','',2,323,1,1,'2026-05-24 00:19:36',NULL,'2026-05-24 01:09:44',NULL,1),(326,'查询订单列表','','xianyu:orderList','',2,322,1,1,'2026-05-24 00:19:36',NULL,'2026-05-24 00:19:36',NULL,0),(2058226506463195137,'删除文件','','oss:delete','',2,230,1,1,'2026-05-24 00:40:14',NULL,'2026-05-24 00:40:14',NULL,0),(2058226506534498305,'上传文件','','oss:upload','',2,230,2,1,'2026-05-24 00:40:14',NULL,'2026-05-24 00:40:14',NULL,0),(2058233242448420866,'查询权限列表','','authority:list','',2,130,1,1,'2026-05-24 01:08:12',NULL,'2026-05-24 01:08:12',NULL,0),(2058234205552779265,'查询地区列表','','region:list','',2,323,1,1,'2026-05-24 01:10:49',NULL,'2026-05-24 01:10:49',NULL,0),(2063271067371704321,'免押平台','/deposit-platform','deposit-platform','Coin',1,0,17,1,'2026-06-06 22:45:31',NULL,'2026-06-06 22:45:31',1,0),(2063271067451396098,'运营平台','/platform','platform','Coin',1,0,18,1,'2026-06-06 22:45:31',NULL,'2026-06-06 22:45:31',NULL,0),(2063271067514310658,'新增免押平台','','deposit-platform:create','',2,2063271067371704321,1,1,'2026-06-06 22:45:31',NULL,'2026-06-06 22:45:31',1,0),(2063271067581419522,'删除免押平台','','deposit-platform:delete','',2,2063271067371704321,2,1,'2026-06-06 22:45:31',NULL,'2026-06-06 22:45:31',1,0),(2063271067644334081,'查询免押平台列表','','deposit-platform:list','',2,2063271067371704321,3,1,'2026-06-06 22:45:31',NULL,'2026-06-06 22:45:31',1,0),(2063271067707248641,'查询免押平台详情','','deposit-platform:query','',2,2063271067371704321,4,1,'2026-06-06 22:45:31',NULL,'2026-06-06 22:45:31',1,0),(2063271067765968898,'修改免押平台','','deposit-platform:update','',2,2063271067371704321,5,1,'2026-06-06 22:45:31',NULL,'2026-06-06 22:45:31',1,0),(2063271067828883458,'新增运营平台','','platform:create','',2,2063271067451396098,1,1,'2026-06-06 22:45:31',NULL,'2026-06-06 22:45:31',NULL,0),(2063271067887603713,'删除运营平台','','platform:delete','',2,2063271067451396098,2,1,'2026-06-06 22:45:31',NULL,'2026-06-06 22:45:31',NULL,0),(2063271067950518274,'查询运营平台列表','','platform:list','',2,2063271067451396098,3,1,'2026-06-06 22:45:31',NULL,'2026-06-06 22:45:31',NULL,0),(2063271068009238530,'查询运营平台详情','','platform:query','',2,2063271067451396098,4,1,'2026-06-06 22:45:31',NULL,'2026-06-06 22:45:31',NULL,0),(2063271068072153089,'修改运营平台','','platform:update','',2,2063271067451396098,5,1,'2026-06-06 22:45:31',NULL,'2026-06-06 22:45:31',NULL,0),(2065361636301205505,'运营计划','/ops-plan','ops-plan','Coin',1,0,19,1,'2026-06-12 17:12:41',NULL,'2026-06-12 17:12:41',NULL,0),(2065361636355731457,'查询运营计划列表','','ops-plan:list','',2,2065361636301205505,1,1,'2026-06-12 17:12:41',NULL,'2026-06-12 17:12:41',NULL,0),(2066211676619997185,'推广员管理','/promoter','promoter','Coin',1,0,20,1,'2026-06-15 01:30:27',NULL,'2026-06-15 01:30:27',NULL,0),(2066211676687106049,'新增推广员','','promoter:create','',2,2066211676619997185,1,1,'2026-06-15 01:30:27',NULL,'2026-06-15 01:30:27',NULL,0),(2066211676708077569,'删除推广员','','promoter:delete','',2,2066211676619997185,2,1,'2026-06-15 01:30:27',NULL,'2026-06-15 01:30:27',NULL,0),(2066211676729049090,'查询推广员列表','','promoter:list','',2,2066211676619997185,3,1,'2026-06-15 01:30:27',NULL,'2026-06-15 01:30:27',NULL,0),(2066211676750020609,'查询推广员详情','','promoter:query','',2,2066211676619997185,4,1,'2026-06-15 01:30:27',NULL,'2026-06-15 01:30:27',NULL,0),(2066211676766797825,'修改推广员','','promoter:update','',2,2066211676619997185,5,1,'2026-06-15 01:30:27',NULL,'2026-06-15 01:30:27',NULL,0),(2071101576024571905,'运维监控','/monitor','monitor','Coin',1,0,21,1,'2026-06-28 13:21:10',NULL,'2026-06-28 13:21:10',NULL,0),(2071101576079097857,'查看','','monitor:view','',2,2071101576024571905,1,1,'2026-06-28 13:21:10',NULL,'2026-06-28 13:21:10',NULL,0),(2076693702548578306,'查看全部租赁订单','','rental-order:view-all','',2,170,6,1,'2026-07-13 23:42:16',NULL,'2026-07-13 23:42:16',NULL,0),(2080080985393917953,'牛牛免押','/niuniu','niuniu','Coin',1,0,22,1,'2026-07-23 08:02:08',NULL,'2026-07-23 08:02:08',NULL,0),(2080080985473609730,'niuniu:detail','','niuniu:detail','',2,2080080985393917953,1,1,'2026-07-23 08:02:08',NULL,'2026-07-23 08:02:08',NULL,0),(2080080985498775554,'查询牛牛免押列表','','niuniu:list','',2,2080080985393917953,2,1,'2026-07-23 08:02:08',NULL,'2026-07-23 08:02:08',NULL,0),(2080080985528135681,'niuniu:risk','','niuniu:risk','',2,2080080985393917953,3,1,'2026-07-23 08:02:08',NULL,'2026-07-23 08:02:08',NULL,0),(2080080985549107201,'同步牛牛订单','','niuniu:sync','',2,2080080985393917953,4,1,'2026-07-23 08:02:08',NULL,'2026-07-23 08:02:08',NULL,0),(2080080985574273025,'修改牛牛免押','','niuniu:update','',2,2080080985393917953,5,1,'2026-07-23 08:02:08',NULL,'2026-07-23 08:02:08',NULL,0);

INSERT INTO `sys_role` VALUES (1,'管理员','ADMIN','系统管理员',1,1,'2026-05-15 23:42:24',1,'2026-05-15 23:42:24',1,0),(2,'普通用户','USER','普通用户',2,1,'2026-05-15 23:42:24',1,'2026-05-15 23:42:24',1,0),(3,'财务','FINANCE','财务人员，可查看资金和分账',3,1,'2026-05-23 00:03:07',NULL,'2026-05-23 00:03:07',NULL,0);

INSERT INTO `sys_role_authority` VALUES (2066807859683930114,2,100,'2026-06-16 16:59:28',1,'2026-06-16 16:59:28',1,0),(2066807859696513026,2,260,'2026-06-16 16:59:28',1,'2026-06-16 16:59:28',1,0),(2066807859709095938,2,262,'2026-06-16 16:59:28',1,'2026-06-16 16:59:28',1,0),(2066807859717484546,2,277,'2026-06-16 16:59:28',1,'2026-06-16 16:59:28',1,0),(2066807859742650370,2,282,'2026-06-16 16:59:28',1,'2026-06-16 16:59:28',1,0),(2066807859780399106,2,287,'2026-06-16 16:59:28',1,'2026-06-16 16:59:28',1,0),(2066807859792982018,2,170,'2026-06-16 16:59:28',1,'2026-06-16 16:59:28',1,0),(2066807859805564930,2,292,'2026-06-16 16:59:28',1,'2026-06-16 16:59:28',1,0),(2066807859813953538,2,293,'2026-06-16 16:59:28',1,'2026-06-16 16:59:28',1,0),(2066807859830730754,2,294,'2026-06-16 16:59:28',1,'2026-06-16 16:59:28',1,0),(2066807859839119362,2,295,'2026-06-16 16:59:28',1,'2026-06-16 16:59:28',1,0),(2066807859851702274,2,297,'2026-06-16 16:59:28',1,'2026-06-16 16:59:28',1,0),(2066807859864285186,2,180,'2026-06-16 16:59:28',1,'2026-06-16 16:59:28',1,0),(2066807859876868097,2,298,'2026-06-16 16:59:28',1,'2026-06-16 16:59:28',1,0),(2066807859876868098,2,299,'2026-06-16 16:59:28',1,'2026-06-16 16:59:28',1,0),(2066807859897839617,2,300,'2026-06-16 16:59:28',1,'2026-06-16 16:59:28',1,0),(2066807859910422530,2,301,'2026-06-16 16:59:28',1,'2026-06-16 16:59:28',1,0),(2066807859918811138,2,302,'2026-06-16 16:59:28',1,'2026-06-16 16:59:28',1,0),(2066807859927199746,2,190,'2026-06-16 16:59:28',1,'2026-06-16 16:59:28',1,0),(2066807859935588354,2,303,'2026-06-16 16:59:28',1,'2026-06-16 16:59:28',1,0),(2066807859943976962,2,304,'2026-06-16 16:59:28',1,'2026-06-16 16:59:28',1,0),(2066807859943976963,2,305,'2026-06-16 16:59:28',1,'2026-06-16 16:59:28',1,0),(2066807859964948482,2,306,'2026-06-16 16:59:28',1,'2026-06-16 16:59:28',1,0),(2066807859977531394,2,310,'2026-06-16 16:59:28',1,'2026-06-16 16:59:28',1,0),(2066807859985920002,2,230,'2026-06-16 16:59:28',1,'2026-06-16 16:59:28',1,0),(2066807859998502914,2,2058226506463195137,'2026-06-16 16:59:28',1,'2026-06-16 16:59:28',1,0),(2066807860011085826,2,2058226506534498305,'2026-06-16 16:59:28',1,'2026-06-16 16:59:28',1,0),(2066807860019474433,2,323,'2026-06-16 16:59:28',1,'2026-06-16 16:59:28',1,0),(2066807860032057346,2,2058234205552779265,'2026-06-16 16:59:28',1,'2026-06-16 16:59:28',1,0),(2066807860040445954,2,2063271067644334081,'2026-06-16 16:59:28',1,'2026-06-16 16:59:28',1,0),(2066807860053028865,2,2063271067707248641,'2026-06-16 16:59:28',1,'2026-06-16 16:59:28',1,0),(2066807860061417474,2,2063271067950518274,'2026-06-16 16:59:28',1,'2026-06-16 16:59:28',1,0),(2066807860074000386,2,2063271068009238530,'2026-06-16 16:59:28',1,'2026-06-16 16:59:28',1,0),(2066807860082388993,2,2065361636301205505,'2026-06-16 16:59:28',1,'2026-06-16 16:59:28',1,0),(2066807860090777602,2,2065361636355731457,'2026-06-16 16:59:28',1,'2026-06-16 16:59:28',1,0),(2066807860103360513,2,2066211676729049090,'2026-06-16 16:59:28',1,'2026-06-16 16:59:28',1,0),(2066807860111749121,2,2066211676750020609,'2026-06-16 16:59:28',1,'2026-06-16 16:59:28',1,0),(2071101993399762945,1,100,'2026-06-28 13:22:49',1,'2026-06-28 13:22:49',1,0),(2071101993454288898,1,260,'2026-06-28 13:22:49',1,'2026-06-28 13:22:49',1,0),(2071101993508814850,1,110,'2026-06-28 13:22:49',1,'2026-06-28 13:22:49',1,0),(2071101993533980674,1,262,'2026-06-28 13:22:49',1,'2026-06-28 13:22:49',1,0),(2071101993563340801,1,263,'2026-06-28 13:22:49',1,'2026-06-28 13:22:49',1,0),(2071101993613672450,1,264,'2026-06-28 13:22:49',1,'2026-06-28 13:22:49',1,0),(2071101993643032577,1,265,'2026-06-28 13:22:49',1,'2026-06-28 13:22:49',1,0),(2071101993689169922,1,266,'2026-06-28 13:22:49',1,'2026-06-28 13:22:49',1,0),(2071101993726918658,1,261,'2026-06-28 13:22:49',1,'2026-06-28 13:22:49',1,0),(2071101993785638913,1,140,'2026-06-28 13:22:49',1,'2026-06-28 13:22:49',1,0),(2071101993827581953,1,277,'2026-06-28 13:22:49',1,'2026-06-28 13:22:49',1,0),(2071101993848553474,1,278,'2026-06-28 13:22:49',1,'2026-06-28 13:22:49',1,0),(2071101993886302210,1,279,'2026-06-28 13:22:49',1,'2026-06-28 13:22:49',1,0),(2071101993915662338,1,280,'2026-06-28 13:22:49',1,'2026-06-28 13:22:49',1,0),(2071101993940828161,1,281,'2026-06-28 13:22:49',1,'2026-06-28 13:22:49',1,0),(2071101993961799681,1,150,'2026-06-28 13:22:49',1,'2026-06-28 13:22:49',1,0),(2071101993982771201,1,282,'2026-06-28 13:22:49',1,'2026-06-28 13:22:49',1,0),(2071101994070851586,1,283,'2026-06-28 13:22:49',1,'2026-06-28 13:22:49',1,0),(2071101994104406017,1,284,'2026-06-28 13:22:49',1,'2026-06-28 13:22:49',1,0),(2071101994129571842,1,285,'2026-06-28 13:22:49',1,'2026-06-28 13:22:49',1,0),(2071101994154737665,1,286,'2026-06-28 13:22:49',1,'2026-06-28 13:22:49',1,0),(2071101994184097794,1,160,'2026-06-28 13:22:49',1,'2026-06-28 13:22:49',1,0),(2071101994230235138,1,287,'2026-06-28 13:22:49',1,'2026-06-28 13:22:49',1,0),(2071101994263789569,1,288,'2026-06-28 13:22:49',1,'2026-06-28 13:22:49',1,0),(2071101994288955393,1,289,'2026-06-28 13:22:49',1,'2026-06-28 13:22:49',1,0),(2071101994318315522,1,290,'2026-06-28 13:22:49',1,'2026-06-28 13:22:49',1,0),(2071101994330898434,1,291,'2026-06-28 13:22:49',1,'2026-06-28 13:22:49',1,0),(2071101994351869954,1,170,'2026-06-28 13:22:49',1,'2026-06-28 13:22:49',1,0),(2071101994385424386,1,292,'2026-06-28 13:22:49',1,'2026-06-28 13:22:49',1,0),(2071101994406395905,1,293,'2026-06-28 13:22:49',1,'2026-06-28 13:22:49',1,0),(2071101994452533249,1,294,'2026-06-28 13:22:49',1,'2026-06-28 13:22:49',1,0),(2071101994490281985,1,295,'2026-06-28 13:22:49',1,'2026-06-28 13:22:49',1,0),(2071101994532225025,1,297,'2026-06-28 13:22:49',1,'2026-06-28 13:22:49',1,0),(2071101994616111105,1,180,'2026-06-28 13:22:49',1,'2026-06-28 13:22:49',1,0),(2071101994658054145,1,298,'2026-06-28 13:22:49',1,'2026-06-28 13:22:49',1,0),(2071101994691608578,1,299,'2026-06-28 13:22:49',1,'2026-06-28 13:22:49',1,0),(2071101994712580098,1,300,'2026-06-28 13:22:49',1,'2026-06-28 13:22:49',1,0),(2071101994750328833,1,301,'2026-06-28 13:22:49',1,'2026-06-28 13:22:49',1,0),(2071101994792271873,1,302,'2026-06-28 13:22:49',1,'2026-06-28 13:22:49',1,0),(2071101994821632002,1,190,'2026-06-28 13:22:49',1,'2026-06-28 13:22:49',1,0),(2071101994842603521,1,303,'2026-06-28 13:22:49',1,'2026-06-28 13:22:49',1,0),(2071101994863575041,1,304,'2026-06-28 13:22:49',1,'2026-06-28 13:22:49',1,0),(2071101994901323778,1,305,'2026-06-28 13:22:49',1,'2026-06-28 13:22:49',1,0),(2071101994943266818,1,200,'2026-06-28 13:22:49',1,'2026-06-28 13:22:49',1,0),(2071101995018764290,1,306,'2026-06-28 13:22:49',1,'2026-06-28 13:22:49',1,0),(2071101995073290242,1,307,'2026-06-28 13:22:49',1,'2026-06-28 13:22:49',1,0),(2071101995115233282,1,308,'2026-06-28 13:22:50',1,'2026-06-28 13:22:50',1,0),(2071101995148787714,1,309,'2026-06-28 13:22:50',1,'2026-06-28 13:22:50',1,0),(2071101995186536449,1,310,'2026-06-28 13:22:50',1,'2026-06-28 13:22:50',1,0),(2071101995211702273,1,311,'2026-06-28 13:22:50',1,'2026-06-28 13:22:50',1,0),(2071101995245256705,1,320,'2026-06-28 13:22:50',1,'2026-06-28 13:22:50',1,0),(2071101995278811137,1,210,'2026-06-28 13:22:50',1,'2026-06-28 13:22:50',1,0),(2071101995308171265,1,312,'2026-06-28 13:22:50',1,'2026-06-28 13:22:50',1,0),(2071101995404640257,1,120,'2026-06-28 13:22:50',1,'2026-06-28 13:22:50',1,0),(2071101995442388993,1,268,'2026-06-28 13:22:50',1,'2026-06-28 13:22:50',1,0),(2071101995471749122,1,269,'2026-06-28 13:22:50',1,'2026-06-28 13:22:50',1,0),(2071101995526275074,1,270,'2026-06-28 13:22:50',1,'2026-06-28 13:22:50',1,0),(2071101995568218113,1,271,'2026-06-28 13:22:50',1,'2026-06-28 13:22:50',1,0),(2071101995605966849,1,272,'2026-06-28 13:22:50',1,'2026-06-28 13:22:50',1,0),(2071101995660492802,1,267,'2026-06-28 13:22:50',1,'2026-06-28 13:22:50',1,0),(2071101995735990273,1,130,'2026-06-28 13:22:50',1,'2026-06-28 13:22:50',1,0),(2071101995769544706,1,2058233242448420866,'2026-06-28 13:22:50',1,'2026-06-28 13:22:50',1,0),(2071101995807293441,1,274,'2026-06-28 13:22:50',1,'2026-06-28 13:22:50',1,0),(2071101995849236481,1,275,'2026-06-28 13:22:50',1,'2026-06-28 13:22:50',1,0),(2071101995891179522,1,276,'2026-06-28 13:22:50',1,'2026-06-28 13:22:50',1,0),(2071101995941511169,1,324,'2026-06-28 13:22:50',1,'2026-06-28 13:22:50',1,0),(2071101996008620033,1,220,'2026-06-28 13:22:50',1,'2026-06-28 13:22:50',1,0),(2071101996058951682,1,230,'2026-06-28 13:22:50',1,'2026-06-28 13:22:50',1,0),(2071101996088311810,1,2058226506463195137,'2026-06-28 13:22:50',1,'2026-06-28 13:22:50',1,0),(2071101996134449153,1,2058226506534498305,'2026-06-28 13:22:50',1,'2026-06-28 13:22:50',1,0),(2071101996180586498,1,322,'2026-06-28 13:22:50',1,'2026-06-28 13:22:50',1,0),(2071101996205752321,1,326,'2026-06-28 13:22:50',1,'2026-06-28 13:22:50',1,0),(2071101996239306754,1,323,'2026-06-28 13:22:50',1,'2026-06-28 13:22:50',1,0),(2071101996272861186,1,2058234205552779265,'2026-06-28 13:22:50',1,'2026-06-28 13:22:50',1,0),(2071101996331581441,1,2063271067371704321,'2026-06-28 13:22:50',1,'2026-06-28 13:22:50',1,0),(2071101996360941569,1,2063271067514310658,'2026-06-28 13:22:50',1,'2026-06-28 13:22:50',1,0),(2071101996411273217,1,2063271067581419522,'2026-06-28 13:22:50',1,'2026-06-28 13:22:50',1,0),(2071101996440633346,1,2063271067644334081,'2026-06-28 13:22:50',1,'2026-06-28 13:22:50',1,0),(2071101996469993473,1,2063271067707248641,'2026-06-28 13:22:50',1,'2026-06-28 13:22:50',1,0),(2071101996511936513,1,2063271067765968898,'2026-06-28 13:22:50',1,'2026-06-28 13:22:50',1,0),(2071101996553879553,1,2063271067451396098,'2026-06-28 13:22:50',1,'2026-06-28 13:22:50',1,0),(2071101996579045377,1,2063271067828883458,'2026-06-28 13:22:50',1,'2026-06-28 13:22:50',1,0),(2071101996604211202,1,2063271067887603713,'2026-06-28 13:22:50',1,'2026-06-28 13:22:50',1,0),(2071101996633571329,1,2063271067950518274,'2026-06-28 13:22:50',1,'2026-06-28 13:22:50',1,0),(2071101996662931457,1,2063271068009238530,'2026-06-28 13:22:50',1,'2026-06-28 13:22:50',1,0),(2071101996717457409,1,2063271068072153089,'2026-06-28 13:22:50',1,'2026-06-28 13:22:50',1,0),(2071101996755206146,1,2065361636301205505,'2026-06-28 13:22:50',1,'2026-06-28 13:22:50',1,0),(2071101996797149185,1,2065361636355731457,'2026-06-28 13:22:50',1,'2026-06-28 13:22:50',1,0),(2071101996847480834,1,2066211676619997185,'2026-06-28 13:22:50',1,'2026-06-28 13:22:50',1,0),(2071101996876840962,1,2066211676687106049,'2026-06-28 13:22:50',1,'2026-06-28 13:22:50',1,0),(2071101996897812481,1,2066211676708077569,'2026-06-28 13:22:50',1,'2026-06-28 13:22:50',1,0),(2071101996960727041,1,2066211676729049090,'2026-06-28 13:22:50',1,'2026-06-28 13:22:50',1,0),(2071101996994281473,1,2066211676750020609,'2026-06-28 13:22:50',1,'2026-06-28 13:22:50',1,0),(2071101997027835906,1,2066211676766797825,'2026-06-28 13:22:50',1,'2026-06-28 13:22:50',1,0),(2071101997048807426,1,2071101576024571905,'2026-06-28 13:22:50',1,'2026-06-28 13:22:50',1,0),(2071101997086556162,1,2071101576079097857,'2026-06-28 13:22:50',1,'2026-06-28 13:22:50',1,0),(2076693702699573250,1,2076693702548578306,'2026-07-13 23:42:16',NULL,'2026-07-13 23:42:16',NULL,0),(2080080985700102145,1,2080080985473609730,'2026-07-23 08:02:08',NULL,'2026-07-23 08:02:08',NULL,0),(2080080985708490753,1,2080080985498775554,'2026-07-23 08:02:08',NULL,'2026-07-23 08:02:08',NULL,0),(2080080985729462274,1,2080080985528135681,'2026-07-23 08:02:08',NULL,'2026-07-23 08:02:08',NULL,0),(2080080985754628098,1,2080080985549107201,'2026-07-23 08:02:08',NULL,'2026-07-23 08:02:08',NULL,0),(2080080985763016705,1,2080080985574273025,'2026-07-23 08:02:08',NULL,'2026-07-23 08:02:08',NULL,0);

INSERT INTO sys_user (id, username, password, name, sex, mobile, email, avatar, status, create_time, create_user, modify_time, modify_user, delete_status)
VALUES (1, 'admin', SHA2(@initial_password, 256), '管理员', NULL, NULL, NULL, NULL, 1, NOW(), 1, NOW(), 1, 0);

INSERT INTO sys_user_role (id, user_id, role_id, create_time, create_user, modify_time, modify_user, delete_status)
VALUES (1, 1, 1, NOW(), 1, NOW(), 1, 0);

SET NAMES utf8mb4;
SET NAMES utf8mb4;

CREATE TABLE `xianyu_seller_account` (
  `id` bigint NOT NULL COMMENT '主键',
  `platform_merchant_id` bigint DEFAULT NULL COMMENT '关联运营商户ID',
  `name` varchar(100) NOT NULL COMMENT '运营商户名称冗余快照',
  `cookie` text COMMENT '卖家中心 Cookie',
  `cookie_updated_time` datetime DEFAULT NULL,
  `session_identity_hash` varchar(64) DEFAULT NULL COMMENT '会话诊断哈希',
  `session_status` varchar(16) NOT NULL DEFAULT 'UNKNOWN' COMMENT 'UNKNOWN/VALID/EXPIRED/ERROR',
  `session_checked_time` datetime DEFAULT NULL,
  `session_error_code` varchar(100) DEFAULT NULL,
  `enabled` tinyint(1) NOT NULL DEFAULT '1',
  `sync_enabled` tinyint(1) NOT NULL DEFAULT '0',
  `auto_sync_rental_enabled` tinyint(1) NOT NULL DEFAULT '0' COMMENT '遗留兼容字段，固定关闭；ERP转单必须人工确认',
  `last_sync_time` datetime DEFAULT NULL,
  `last_sync_success` tinyint(1) DEFAULT NULL,
  `last_sync_message` varchar(500) DEFAULT NULL,
  `create_time` datetime DEFAULT CURRENT_TIMESTAMP,
  `create_user` bigint DEFAULT NULL,
  `modify_time` datetime DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
  `modify_user` bigint DEFAULT NULL,
  `delete_status` tinyint(1) NOT NULL DEFAULT '0',
  `active_platform_merchant_id` bigint GENERATED ALWAYS AS (CASE WHEN `delete_status`=0 AND `enabled`=1 THEN `platform_merchant_id` ELSE NULL END) STORED,
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_xianyu_seller_account_active_merchant` (`active_platform_merchant_id`),
  KEY `idx_xianyu_seller_account_merchant` (`platform_merchant_id`),
  KEY `idx_xianyu_seller_account_enabled` (`enabled`,`sync_enabled`,`delete_status`),
  KEY `idx_xianyu_seller_session_identity` (`session_identity_hash`),
  KEY `idx_xianyu_seller_account_session_alert` (`enabled`,`session_status`,`delete_status`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='闲鱼卖家账号';

CREATE TABLE `xianyu_seller_order` (
  `id` bigint NOT NULL COMMENT '主键',
  `order_id` varchar(64) NOT NULL COMMENT '闲鱼卖家订单号',
  `account_id` bigint DEFAULT NULL COMMENT '所属闲鱼卖家账号 ID',
  `account_name` varchar(100) DEFAULT NULL COMMENT '账号名称快照',
  `item_id` varchar(64) DEFAULT NULL,
  `order_status` varchar(64) DEFAULT NULL,
  `query_code` varchar(32) DEFAULT NULL,
  `title` varchar(500) DEFAULT NULL,
  `buyer_id` varchar(64) DEFAULT NULL,
  `buyer_nick` varchar(128) DEFAULT NULL,
  `quantity` int DEFAULT NULL,
  `amount` decimal(12,2) DEFAULT NULL COMMENT '客户实付总额（兼容旧口径）',
  `rental_amount` decimal(12,2) DEFAULT NULL COMMENT '上游可验证租金',
  `shipping_fee` decimal(12,2) DEFAULT NULL COMMENT '客户支付的可验证运费',
  `amount_breakdown_status` varchar(32) DEFAULT NULL COMMENT 'VERIFIED / UNRESOLVED',
  `amount_breakdown_message` varchar(255) DEFAULT NULL COMMENT '金额拆分来源或待核对原因',
  `order_create_time` varchar(64) DEFAULT NULL,
  `order_paid_time` varchar(64) DEFAULT NULL,
  `order_consign_time` varchar(64) DEFAULT NULL,
  `order_finish_time` varchar(64) DEFAULT NULL,
  `rental_start_date` date DEFAULT NULL,
  `rental_end_date` date DEFAULT NULL,
  `rental_days` int DEFAULT NULL,
  `rental_period_text` varchar(128) DEFAULT NULL,
  `receiver_name` varchar(64) DEFAULT NULL,
  `receiver_mobile` varchar(32) DEFAULT NULL,
  `receiver_address` varchar(255) DEFAULT NULL,
  `receiver_info_masked` tinyint(1) DEFAULT NULL,
  `cover_image_url` varchar(500) DEFAULT NULL,
  `rental_order_id` bigint DEFAULT NULL,
  `raw_payload` longtext,
  `last_sync_time` datetime DEFAULT NULL,
  `create_time` datetime DEFAULT CURRENT_TIMESTAMP,
  `create_user` bigint DEFAULT NULL,
  `modify_time` datetime DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
  `modify_user` bigint DEFAULT NULL,
  `delete_status` tinyint(1) NOT NULL DEFAULT '0',
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_xianyu_seller_order_order_id` (`order_id`),
  KEY `idx_xianyu_seller_order_account_id` (`account_id`),
  KEY `idx_xianyu_seller_order_status` (`order_status`),
  KEY `idx_xianyu_seller_order_rental_order_id` (`rental_order_id`),
  KEY `idx_xianyu_seller_order_last_sync_time` (`last_sync_time`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='闲鱼卖家订单同步快照';

SET NAMES utf8mb4;
DELIMITER $$

DROP PROCEDURE IF EXISTS add_niuniu_qrcode_intent_column$$
CREATE PROCEDURE add_niuniu_qrcode_intent_column(IN column_name_value VARCHAR(64), IN column_definition TEXT)
BEGIN
  IF NOT EXISTS (
    SELECT 1 FROM information_schema.columns
    WHERE table_schema = DATABASE()
      AND table_name = 'niuniu_qrcode_request'
      AND column_name = column_name_value
  ) THEN
    SET @ddl = CONCAT('ALTER TABLE `niuniu_qrcode_request` ADD COLUMN `',
                      column_name_value, '` ', column_definition);
    PREPARE statement_to_run FROM @ddl;
    EXECUTE statement_to_run;
    DEALLOCATE PREPARE statement_to_run;
  END IF;
END$$

CALL add_niuniu_qrcode_intent_column('rental_order_id', 'bigint DEFAULT NULL COMMENT ''生成免押码的ERP租赁订单ID''')$$
CALL add_niuniu_qrcode_intent_column('deposit_amount', 'decimal(12,2) DEFAULT NULL COMMENT ''提交给牛牛的免押金额''')$$
CALL add_niuniu_qrcode_intent_column('total_rent_price', 'decimal(12,2) DEFAULT NULL COMMENT ''提交给牛牛的总租金''')$$
CALL add_niuniu_qrcode_intent_column('rent_start_date', 'date DEFAULT NULL COMMENT ''提交给牛牛的租期开始日期''')$$
CALL add_niuniu_qrcode_intent_column('rent_end_date', 'date DEFAULT NULL COMMENT ''提交给牛牛的租期结束日期''')$$
CALL add_niuniu_qrcode_intent_column('guarantee_days', 'int DEFAULT NULL COMMENT ''提交给牛牛的免押天数''')$$
CALL add_niuniu_qrcode_intent_column('order_title', 'varchar(200) DEFAULT NULL COMMENT ''生成时的免押物品名称''')$$
CALL add_niuniu_qrcode_intent_column('link_status', 'varchar(32) DEFAULT NULL COMMENT ''PENDING/LINKED/CONFLICT/SKIPPED''')$$
CALL add_niuniu_qrcode_intent_column('linked_external_order_no', 'varchar(64) DEFAULT NULL COMMENT ''匹配到的牛牛免押订单号''')$$
CALL add_niuniu_qrcode_intent_column('linked_at', 'datetime DEFAULT NULL COMMENT ''自动或人工关联确认时间''')$$
CALL add_niuniu_qrcode_intent_column('conflict_reason', 'varchar(500) DEFAULT NULL COMMENT ''未自动关联或冲突原因''')$$
DROP PROCEDURE add_niuniu_qrcode_intent_column$$

DROP PROCEDURE IF EXISTS add_niuniu_qrcode_intent_indexes$$
CREATE PROCEDURE add_niuniu_qrcode_intent_indexes()
BEGIN
  IF NOT EXISTS (
    SELECT 1 FROM information_schema.statistics
    WHERE table_schema = DATABASE()
      AND table_name = 'niuniu_qrcode_request'
      AND index_name = 'idx_niuniu_qrcode_autolink'
  ) THEN
    CREATE INDEX `idx_niuniu_qrcode_autolink`
      ON `niuniu_qrcode_request` (`status`, `link_status`, `rental_order_id`);
  END IF;
  IF NOT EXISTS (
    SELECT 1 FROM information_schema.statistics
    WHERE table_schema = DATABASE()
      AND table_name = 'niuniu_qrcode_request'
      AND index_name = 'idx_niuniu_qrcode_linked_no'
  ) THEN
    CREATE INDEX `idx_niuniu_qrcode_linked_no`
      ON `niuniu_qrcode_request` (`linked_external_order_no`);
  END IF;
END$$
CALL add_niuniu_qrcode_intent_indexes()$$
DROP PROCEDURE add_niuniu_qrcode_intent_indexes$$

DELIMITER ;

SET NAMES utf8mb4;
DELIMITER $$

DROP PROCEDURE IF EXISTS add_equipment_qr_and_guide$$
CREATE PROCEDURE add_equipment_qr_and_guide()
BEGIN
  IF NOT EXISTS (
    SELECT 1 FROM information_schema.columns
    WHERE table_schema = DATABASE() AND table_name = 'eq_equipment' AND column_name = 'qr_token'
  ) THEN
    ALTER TABLE `eq_equipment`
      ADD COLUMN `qr_token` VARCHAR(32) NULL COMMENT '设备二维码标识（随机串，公开页凭它查设备）';
  END IF;

  IF NOT EXISTS (
    SELECT 1 FROM information_schema.statistics
    WHERE table_schema = DATABASE() AND table_name = 'eq_equipment' AND index_name = 'uk_equipment_qr_token'
  ) THEN
    CREATE UNIQUE INDEX `uk_equipment_qr_token` ON `eq_equipment` (`qr_token`);
  END IF;

  IF NOT EXISTS (
    SELECT 1 FROM information_schema.columns
    WHERE table_schema = DATABASE() AND table_name = 'eq_category' AND column_name = 'usage_guide'
  ) THEN
    ALTER TABLE `eq_category`
      ADD COLUMN `usage_guide` TEXT NULL COMMENT '该机型使用教程（客户扫码可见）';
  END IF;

  IF NOT EXISTS (
    SELECT 1 FROM information_schema.columns
    WHERE table_schema = DATABASE() AND table_name = 'eq_category' AND column_name = 'param_tips'
  ) THEN
    ALTER TABLE `eq_category`
      ADD COLUMN `param_tips` TEXT NULL COMMENT '该机型推荐参数/调校建议（客户扫码可见）';
  END IF;
END$$

CALL add_equipment_qr_and_guide()$$
DROP PROCEDURE add_equipment_qr_and_guide$$

DELIMITER ;

DELIMITER $$

DROP PROCEDURE IF EXISTS add_category_guide_sections$$
CREATE PROCEDURE add_category_guide_sections()
BEGIN
  IF NOT EXISTS (
    SELECT 1 FROM information_schema.columns
    WHERE table_schema = DATABASE()
      AND table_name = 'eq_category'
      AND column_name = 'guide_sections'
  ) THEN
    ALTER TABLE `eq_category`
      ADD COLUMN `guide_sections` MEDIUMTEXT NULL COMMENT '客户扫码页机型说明（章节+内容块 JSON）';
  END IF;
END$$

CALL add_category_guide_sections()$$
DROP PROCEDURE add_category_guide_sections$$

DELIMITER ;

SET NAMES utf8mb4;
DELIMITER $$

DROP PROCEDURE IF EXISTS add_accessory_module$$
CREATE PROCEDURE add_accessory_module()
BEGIN

  IF NOT EXISTS (
    SELECT 1 FROM information_schema.tables
    WHERE table_schema = DATABASE() AND table_name = 'eq_accessory'
  ) THEN
    CREATE TABLE `eq_accessory` (
      `id` bigint NOT NULL AUTO_INCREMENT,
      `name` varchar(64) NOT NULL COMMENT '配件名称',
      `sku` varchar(64) DEFAULT NULL COMMENT '配件编号',
      `unit_price` decimal(10,2) NOT NULL DEFAULT 0.00 COMMENT '单件租赁价',
      `total_qty` int NOT NULL DEFAULT 0 COMMENT '库存总数（不扣减，可用量由应用实时计算）',
      `fit_all` tinyint(1) NOT NULL DEFAULT 1 COMMENT '是否适配全部机型：1-通用，0-仅关联表中的机型',
      `image` varchar(500) DEFAULT NULL COMMENT '配件图片',
      `remark` varchar(500) DEFAULT NULL COMMENT '备注',
      `status` tinyint(1) NOT NULL DEFAULT 1 COMMENT '是否启用：0-停用（不可再被选用），1-启用',
      `create_time` datetime DEFAULT NULL,
      `create_user` bigint DEFAULT NULL,
      `modify_time` datetime DEFAULT NULL,
      `modify_user` bigint DEFAULT NULL,
      `delete_status` tinyint(1) NOT NULL DEFAULT 0,
      PRIMARY KEY (`id`),
      KEY `idx_accessory_status` (`status`, `delete_status`)
    ) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='配件档案';
  END IF;

  IF NOT EXISTS (
    SELECT 1 FROM information_schema.tables
    WHERE table_schema = DATABASE() AND table_name = 'eq_accessory_category'
  ) THEN
    CREATE TABLE `eq_accessory_category` (
      `id` bigint NOT NULL AUTO_INCREMENT,
      `accessory_id` bigint NOT NULL COMMENT '配件ID',
      `category_id` bigint NOT NULL COMMENT '适配的设备分类ID',
      PRIMARY KEY (`id`),
      UNIQUE KEY `uk_accessory_category` (`accessory_id`, `category_id`),
      KEY `idx_ac_category` (`category_id`)
    ) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='配件适配机型';
  END IF;

  IF NOT EXISTS (
    SELECT 1 FROM information_schema.tables
    WHERE table_schema = DATABASE() AND table_name = 'rental_order_accessory'
  ) THEN
    CREATE TABLE `rental_order_accessory` (
      `id` bigint NOT NULL AUTO_INCREMENT,
      `rental_order_id` bigint NOT NULL COMMENT '租赁订单ID',
      `accessory_id` bigint NOT NULL COMMENT '配件ID',
      `accessory_name` varchar(64) NOT NULL COMMENT '下单时的配件名称快照',
      `unit_price` decimal(10,2) NOT NULL DEFAULT 0.00 COMMENT '下单时的单价快照',
      `qty` int NOT NULL DEFAULT 1 COMMENT '数量',
      `amount` decimal(10,2) NOT NULL DEFAULT 0.00 COMMENT '小计 = 单价 × 数量',
      `create_time` datetime DEFAULT NULL,
      `create_user` bigint DEFAULT NULL,
      `modify_time` datetime DEFAULT NULL,
      `modify_user` bigint DEFAULT NULL,
      `delete_status` tinyint(1) NOT NULL DEFAULT 0,
      PRIMARY KEY (`id`),

      KEY `idx_roa_order` (`rental_order_id`, `delete_status`),
      KEY `idx_roa_accessory` (`accessory_id`, `delete_status`)
    ) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='订单随机配件';
  END IF;



  IF NOT EXISTS (
    SELECT 1 FROM information_schema.columns
    WHERE table_schema = DATABASE() AND table_name = 'rental_order' AND column_name = 'accessory_fee'
  ) THEN
    ALTER TABLE `rental_order`
      ADD COLUMN `accessory_fee` decimal(10,2) NOT NULL DEFAULT 0.00 COMMENT '随机配件合计金额';
  END IF;
END$$

CALL add_accessory_module()$$
DROP PROCEDURE add_accessory_module$$

DELIMITER ;

SET NAMES utf8mb4;
DELIMITER $$

DROP PROCEDURE IF EXISTS add_direct_ship_columns$$
CREATE PROCEDURE add_direct_ship_columns()
BEGIN
  IF NOT EXISTS (
    SELECT 1 FROM information_schema.columns
    WHERE table_schema = DATABASE()
      AND table_name = 'rental_order'
      AND column_name = 'direct_ship_to_order_id'
  ) THEN
    ALTER TABLE `rental_order`
      ADD COLUMN `direct_ship_to_order_id` bigint DEFAULT NULL
        COMMENT '本单机器直发给了哪一张订单（验机延迟，本单仍停在退货中）';
  END IF;

  IF NOT EXISTS (
    SELECT 1 FROM information_schema.columns
    WHERE table_schema = DATABASE()
      AND table_name = 'rental_order'
      AND column_name = 'direct_ship_at'
  ) THEN
    ALTER TABLE `rental_order`
      ADD COLUMN `direct_ship_at` datetime DEFAULT NULL COMMENT '直发操作时间';
  END IF;

  IF NOT EXISTS (
    SELECT 1 FROM information_schema.statistics
    WHERE table_schema = DATABASE()
      AND table_name = 'rental_order'
      AND index_name = 'idx_order_direct_ship'
  ) THEN
    CREATE INDEX `idx_order_direct_ship` ON `rental_order` (`direct_ship_to_order_id`);
  END IF;
END$$

CALL add_direct_ship_columns()$$
DROP PROCEDURE add_direct_ship_columns$$

DELIMITER ;

SET NAMES utf8mb4;
CREATE TABLE IF NOT EXISTS `equipment_direct_ship_plan` (
  `id` bigint NOT NULL,
  `equipment_id` bigint NOT NULL,
  `from_order_id` bigint NOT NULL,
  `to_order_id` bigint NOT NULL,
  `min_transport_days` int NOT NULL DEFAULT 2,
  `actual_ship_date` date DEFAULT NULL,
  `expected_delivery_date` date DEFAULT NULL,
  `status` varchar(20) NOT NULL DEFAULT 'PLANNED',
  `actualized_at` datetime DEFAULT NULL,
  `invalid_reason` varchar(255) DEFAULT NULL,
  `create_time` datetime DEFAULT CURRENT_TIMESTAMP,
  `create_user` bigint DEFAULT NULL,
  `modify_time` datetime DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
  `modify_user` bigint DEFAULT NULL,
  `delete_status` tinyint NOT NULL DEFAULT 0,
  `active_from_order_id` bigint GENERATED ALWAYS AS (
    CASE WHEN `delete_status` = 0 AND `status` = 'PLANNED' THEN `from_order_id` ELSE NULL END
  ) STORED,
  `active_to_order_id` bigint GENERATED ALWAYS AS (
    CASE WHEN `delete_status` = 0 AND `status` = 'PLANNED' THEN `to_order_id` ELSE NULL END
  ) STORED,
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_direct_plan_active_from` (`active_from_order_id`),
  UNIQUE KEY `uk_direct_plan_active_to` (`active_to_order_id`),
  KEY `idx_direct_plan_equipment` (`equipment_id`),
  KEY `idx_direct_plan_orders` (`from_order_id`, `to_order_id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

SET NAMES utf8mb4;
SET @pickup_method_column_count := (
    SELECT COUNT(*) FROM information_schema.COLUMNS
    WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'rental_order' AND COLUMN_NAME = 'pickup_method'
);
SET @pickup_method_ddl := IF(
    @pickup_method_column_count = 0,
    'ALTER TABLE rental_order ADD COLUMN pickup_method VARCHAR(16) NOT NULL DEFAULT ''EXPRESS'' COMMENT ''履约方式：EXPRESS-邮寄，SELF-自提'' AFTER return_estimate_days',
    'SELECT ''pickup_method already exists'' AS message'
);
PREPARE pickup_method_bootstrap_stmt FROM @pickup_method_ddl;
EXECUTE pickup_method_bootstrap_stmt;
DEALLOCATE PREPARE pickup_method_bootstrap_stmt;

UPDATE rental_order
SET pickup_method = 'EXPRESS'
WHERE pickup_method IS NULL OR TRIM(pickup_method) = '';

DELIMITER $$
DROP PROCEDURE IF EXISTS verify_rental_order_pickup_method_bootstrap$$
CREATE PROCEDURE verify_rental_order_pickup_method_bootstrap()
BEGIN
  IF EXISTS (SELECT 1 FROM rental_order WHERE pickup_method NOT IN ('EXPRESS', 'SELF')) THEN
    SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT = 'rental_order.pickup_method contains invalid value';
  END IF;
END$$
CALL verify_rental_order_pickup_method_bootstrap()$$
DROP PROCEDURE verify_rental_order_pickup_method_bootstrap$$
DELIMITER ;

ALTER TABLE rental_order
    MODIFY COLUMN pickup_method VARCHAR(16) NOT NULL DEFAULT 'EXPRESS' COMMENT '履约方式：EXPRESS-邮寄，SELF-自提';


SET @pickup_method_check_count := (
    SELECT COUNT(*) FROM information_schema.TABLE_CONSTRAINTS
    WHERE TABLE_SCHEMA = DATABASE()
      AND TABLE_NAME = 'rental_order'
      AND CONSTRAINT_NAME = 'chk_rental_order_pickup_method'
      AND CONSTRAINT_TYPE = 'CHECK'
);
SET @pickup_method_check_is_current := (
    SELECT CASE WHEN COUNT(*) = 1
        AND MAX(
            tc.ENFORCED = 'YES'
            AND LOWER(
                REGEXP_REPLACE(REPLACE(REPLACE(cc.CHECK_CLAUSE, CHAR(96), ''), CHAR(92), ''), '([,(])_[[:alnum:]]+', '$1')
            ) = '(pickup_method in (''express'',''self''))'
        ) = 1
      THEN 1 ELSE 0 END
    FROM information_schema.TABLE_CONSTRAINTS tc
    INNER JOIN information_schema.CHECK_CONSTRAINTS cc
      ON cc.CONSTRAINT_SCHEMA = tc.CONSTRAINT_SCHEMA
     AND cc.CONSTRAINT_NAME = tc.CONSTRAINT_NAME
    WHERE tc.CONSTRAINT_SCHEMA = DATABASE()
      AND tc.TABLE_NAME = 'rental_order'
      AND tc.CONSTRAINT_NAME = 'chk_rental_order_pickup_method'
      AND tc.CONSTRAINT_TYPE = 'CHECK'
);
SET @pickup_method_check_drop_ddl := IF(
    @pickup_method_check_is_current = 0 AND @pickup_method_check_count > 0,
    'ALTER TABLE rental_order DROP CHECK chk_rental_order_pickup_method',
    'SELECT ''chk_rental_order_pickup_method is current'' AS message'
);
PREPARE pickup_method_bootstrap_check_drop_stmt FROM @pickup_method_check_drop_ddl;
EXECUTE pickup_method_bootstrap_check_drop_stmt;
DEALLOCATE PREPARE pickup_method_bootstrap_check_drop_stmt;
SET @pickup_method_check_add_ddl := IF(
    @pickup_method_check_is_current = 0,
    'ALTER TABLE rental_order ADD CONSTRAINT chk_rental_order_pickup_method CHECK (pickup_method IN (''EXPRESS'', ''SELF''))',
    'SELECT ''chk_rental_order_pickup_method is current'' AS message'
);
PREPARE pickup_method_bootstrap_check_add_stmt FROM @pickup_method_check_add_ddl;
EXECUTE pickup_method_bootstrap_check_add_stmt;
DEALLOCATE PREPARE pickup_method_bootstrap_check_add_stmt;

SET NAMES utf8mb4;
SET NAMES utf8mb4;

CREATE TABLE IF NOT EXISTS `schedule_optimization_run` (
  `id` bigint NOT NULL, `run_id` char(36) NOT NULL, `status` varchar(20) NOT NULL,
  `scanned_count` int NOT NULL DEFAULT 0, `suggestion_count` int NOT NULL DEFAULT 0,
  `invalidated_count` int NOT NULL DEFAULT 0, `error_message` varchar(500) DEFAULT NULL,
  `started_at` datetime NOT NULL, `finished_at` datetime DEFAULT NULL,
  `create_time` datetime DEFAULT CURRENT_TIMESTAMP, `create_user` bigint DEFAULT NULL,
  `modify_time` datetime DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP, `modify_user` bigint DEFAULT NULL,
  `delete_status` tinyint(1) NOT NULL DEFAULT 0,
  PRIMARY KEY (`id`), UNIQUE KEY `uk_schedule_optimization_run` (`run_id`),
  KEY `idx_schedule_optimization_run_status` (`status`,`started_at`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='排机优化检测批次';

CREATE TABLE IF NOT EXISTS `schedule_optimization_suggestion` (
  `id` bigint NOT NULL, `suggestion_key` varchar(128) NOT NULL, `basis_hash` char(64) NOT NULL,
  `scan_run_id` char(36) NOT NULL, `suggestion_type` varchar(32) NOT NULL, `status` varchar(20) NOT NULL,
  `rental_order_id` bigint NOT NULL, `current_equipment_id` bigint NOT NULL,
  `recommended_equipment_id` bigint DEFAULT NULL, `reason` varchar(500) NOT NULL,
  `best_plan_json` json DEFAULT NULL, `alternatives_json` json DEFAULT NULL,
  `detected_at` datetime NOT NULL, `last_seen_at` datetime NOT NULL, `applied_at` datetime DEFAULT NULL,
  `ignored_at` datetime DEFAULT NULL, `invalidated_at` datetime DEFAULT NULL, `handled_by` bigint DEFAULT NULL,
  `create_time` datetime DEFAULT CURRENT_TIMESTAMP, `create_user` bigint DEFAULT NULL,
  `modify_time` datetime DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP, `modify_user` bigint DEFAULT NULL,
  `delete_status` tinyint(1) NOT NULL DEFAULT 0,
  PRIMARY KEY (`id`), UNIQUE KEY `uk_schedule_optimization_version` (`suggestion_key`,`basis_hash`),
  KEY `idx_schedule_optimization_pending` (`status`,`suggestion_type`,`detected_at`),
  KEY `idx_schedule_optimization_order` (`rental_order_id`,`status`),
  KEY `idx_schedule_optimization_equipment` (`current_equipment_id`,`status`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='版本化排机优化建议';

CREATE TABLE IF NOT EXISTS `schedule_optimization_notice` (
  `id` bigint NOT NULL, `suggestion_id` bigint NOT NULL, `user_id` bigint NOT NULL,
  `basis_hash` char(64) NOT NULL, `notified_at` datetime DEFAULT NULL, `read_at` datetime DEFAULT NULL,
  `create_time` datetime DEFAULT CURRENT_TIMESTAMP, `create_user` bigint DEFAULT NULL,
  `modify_time` datetime DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP, `modify_user` bigint DEFAULT NULL,
  `delete_status` tinyint(1) NOT NULL DEFAULT 0,
  PRIMARY KEY (`id`), UNIQUE KEY `uk_schedule_optimization_notice` (`suggestion_id`,`user_id`,`basis_hash`),
  KEY `idx_schedule_optimization_notice_user` (`user_id`,`notified_at`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='排机优化用户提醒状态';

CREATE TABLE IF NOT EXISTS `schedule_optimization_audit` (
  `id` bigint NOT NULL, `suggestion_id` bigint NOT NULL, `action` varchar(20) NOT NULL,
  `rental_order_id` bigint NOT NULL, `before_json` json DEFAULT NULL, `after_json` json DEFAULT NULL,
  `idempotency_key` varchar(80) DEFAULT NULL,
  `create_time` datetime DEFAULT CURRENT_TIMESTAMP, `create_user` bigint DEFAULT NULL,
  `modify_time` datetime DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP, `modify_user` bigint DEFAULT NULL,
  `delete_status` tinyint(1) NOT NULL DEFAULT 0,
  PRIMARY KEY (`id`), UNIQUE KEY `uk_schedule_optimization_apply` (`suggestion_id`,`action`,`idempotency_key`),
  KEY `idx_schedule_optimization_audit_order` (`rental_order_id`,`create_time`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='排机优化执行前后镜像';

SET NAMES utf8mb4;
SET NAMES utf8mb4;
CREATE TABLE IF NOT EXISTS `schedule_placement_operation` (
  `id` bigint NOT NULL AUTO_INCREMENT,
  `actor_id` bigint NOT NULL,
  `idempotency_key` varchar(80) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
  `request_hash` char(64) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
  `rental_order_id` bigint DEFAULT NULL,
  `plan_version` varchar(160) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
  `before_json` longtext DEFAULT NULL,
  `after_json` longtext DEFAULT NULL,
  `create_time` datetime DEFAULT CURRENT_TIMESTAMP,
  `create_user` bigint DEFAULT NULL,
  `modify_time` datetime DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
  `modify_user` bigint DEFAULT NULL,
  `delete_status` tinyint(1) NOT NULL DEFAULT 0,
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_schedule_placement_actor_key` (`actor_id`,`idempotency_key`),
  KEY `idx_schedule_placement_order` (`rental_order_id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='新增订单联合排机操作与幂等审计';

SET NAMES utf8mb4;
SET NAMES utf8mb4;
CREATE TABLE IF NOT EXISTS `eq_equipment_sale` (
  `id` bigint NOT NULL,
  `equipment_id` bigint NOT NULL,
  `purchase_price_snapshot` decimal(10,2) NOT NULL COMMENT '卖出时锁定的设备购买价',
  `sale_price` decimal(10,2) NOT NULL COMMENT '卖出金额',
  `sold_at` datetime NOT NULL COMMENT '卖出操作时间',
  `sold_by` bigint DEFAULT NULL COMMENT '卖出操作人',
  `settlement_status` varchar(20) NOT NULL DEFAULT 'UNSETTLED' COMMENT 'UNSETTLED/SETTLED',
  `settlement_date` date DEFAULT NULL COMMENT '人工确认的结算日期',
  `settlement_note` varchar(500) DEFAULT NULL COMMENT '订单号等结算凭证',
  `settled_at` datetime DEFAULT NULL COMMENT '结算操作时间',
  `settled_by` bigint DEFAULT NULL COMMENT '结算操作人',
  `create_time` datetime DEFAULT CURRENT_TIMESTAMP,
  `create_user` bigint DEFAULT NULL,
  `modify_time` datetime DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
  `modify_user` bigint DEFAULT NULL,
  `delete_status` tinyint(1) NOT NULL DEFAULT 0,
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_eq_equipment_sale_equipment` (`equipment_id`),
  KEY `idx_eq_equipment_sale_sold_at` (`sold_at`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='设备卖出与结算记录';

SET NAMES utf8mb4;
CREATE TABLE IF NOT EXISTS rental_order_benefit (
 id BIGINT NOT NULL PRIMARY KEY,
 source_snapshot_id BIGINT NOT NULL, source_order_no VARCHAR(100) NOT NULL,
 account_id BIGINT NOT NULL, item_id VARCHAR(100) NOT NULL,
 rental_order_id BIGINT NULL, last_rental_order_id BIGINT NULL,
 amount DECIMAL(12,3) NOT NULL DEFAULT 30.000,
 platform_merchant_id BIGINT NULL, platform_fee_rate DECIMAL(12,6) NULL,
 platform_fee DECIMAL(12,3) NULL, income_user_id BIGINT NULL, fee_user_id BIGINT NULL,
 refund_amount DECIMAL(12,3) NOT NULL DEFAULT 0,
 fee_refund_amount DECIMAL(12,3) NOT NULL DEFAULT 0,
 review_status VARCHAR(32) NOT NULL DEFAULT 'CLEAR', review_reason VARCHAR(500) NULL,
 source_fingerprint VARCHAR(64) NULL, reviewed_fingerprint VARCHAR(64) NULL,
 reconciliation_note VARCHAR(500) NULL, reviewed_by BIGINT NULL, reviewed_at DATETIME NULL,
 version BIGINT NOT NULL DEFAULT 0,
 create_time DATETIME DEFAULT CURRENT_TIMESTAMP, create_user BIGINT NULL,
 modify_time DATETIME DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP, modify_user BIGINT NULL,
 delete_status TINYINT(1) NOT NULL DEFAULT 0,
 UNIQUE KEY uk_benefit_source (source_snapshot_id),
 UNIQUE KEY uk_benefit_rental (rental_order_id),
 KEY idx_benefit_review (review_status), KEY idx_benefit_account (account_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

SET @benefit_ddl = IF((SELECT COUNT(*) FROM information_schema.columns WHERE table_schema=DATABASE() AND table_name='xianyu_seller_account' AND column_name='benefit_item_ids_json')=0, 'ALTER TABLE `xianyu_seller_account` ADD COLUMN `benefit_item_ids_json` TEXT NULL', 'SELECT 1');
PREPARE benefit_stmt FROM @benefit_ddl; EXECUTE benefit_stmt; DEALLOCATE PREPARE benefit_stmt;

SET @benefit_ddl = IF((SELECT COUNT(*) FROM information_schema.columns WHERE table_schema=DATABASE() AND table_name='xianyu_seller_order' AND column_name='business_type')=0, 'ALTER TABLE `xianyu_seller_order` ADD COLUMN `business_type` VARCHAR(16) NOT NULL DEFAULT ''RENTAL''', 'SELECT 1');
PREPARE benefit_stmt FROM @benefit_ddl; EXECUTE benefit_stmt; DEALLOCATE PREPARE benefit_stmt;

SET @benefit_ddl = IF((SELECT COUNT(*) FROM information_schema.columns WHERE table_schema=DATABASE() AND table_name='rental_order' AND column_name='benefit_record_id')=0, 'ALTER TABLE `rental_order` ADD COLUMN `benefit_record_id` BIGINT NULL', 'SELECT 1');
PREPARE benefit_stmt FROM @benefit_ddl; EXECUTE benefit_stmt; DEALLOCATE PREPARE benefit_stmt;

SET @benefit_ddl = IF((SELECT COUNT(*) FROM information_schema.columns WHERE table_schema=DATABASE() AND table_name='rental_order' AND column_name='benefit_order_no')=0, 'ALTER TABLE `rental_order` ADD COLUMN `benefit_order_no` VARCHAR(100) NULL', 'SELECT 1');
PREPARE benefit_stmt FROM @benefit_ddl; EXECUTE benefit_stmt; DEALLOCATE PREPARE benefit_stmt;

SET @benefit_ddl = IF((SELECT COUNT(*) FROM information_schema.columns WHERE table_schema=DATABASE() AND table_name='rental_order' AND column_name='benefit_income')=0, 'ALTER TABLE `rental_order` ADD COLUMN `benefit_income` DECIMAL(12,3) NULL', 'SELECT 1');
PREPARE benefit_stmt FROM @benefit_ddl; EXECUTE benefit_stmt; DEALLOCATE PREPARE benefit_stmt;

SET @benefit_ddl = IF((SELECT COUNT(*) FROM information_schema.columns WHERE table_schema=DATABASE() AND table_name='rental_order' AND column_name='benefit_platform_fee')=0, 'ALTER TABLE `rental_order` ADD COLUMN `benefit_platform_fee` DECIMAL(12,3) NULL', 'SELECT 1');
PREPARE benefit_stmt FROM @benefit_ddl; EXECUTE benefit_stmt; DEALLOCATE PREPARE benefit_stmt;

SET @benefit_ddl = IF((SELECT COUNT(*) FROM information_schema.columns WHERE table_schema=DATABASE() AND table_name='rental_order' AND column_name='benefit_review_status')=0, 'ALTER TABLE `rental_order` ADD COLUMN `benefit_review_status` VARCHAR(32) NULL', 'SELECT 1');
PREPARE benefit_stmt FROM @benefit_ddl; EXECUTE benefit_stmt; DEALLOCATE PREPARE benefit_stmt;

SET @benefit_ddl = IF((SELECT COUNT(*) FROM information_schema.columns WHERE table_schema=DATABASE() AND table_name='rental_order' AND column_name='benefit_income_user_id')=0, 'ALTER TABLE `rental_order` ADD COLUMN `benefit_income_user_id` BIGINT NULL', 'SELECT 1');
PREPARE benefit_stmt FROM @benefit_ddl; EXECUTE benefit_stmt; DEALLOCATE PREPARE benefit_stmt;

SET @benefit_ddl = IF((SELECT COUNT(*) FROM information_schema.columns WHERE table_schema=DATABASE() AND table_name='rental_order' AND column_name='benefit_fee_user_id')=0, 'ALTER TABLE `rental_order` ADD COLUMN `benefit_fee_user_id` BIGINT NULL', 'SELECT 1');
PREPARE benefit_stmt FROM @benefit_ddl; EXECUTE benefit_stmt; DEALLOCATE PREPARE benefit_stmt;

SET NAMES utf8mb4;
CREATE TABLE IF NOT EXISTS scan_action_journal (
    request_id CHAR(36) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    order_id BIGINT NOT NULL,
    equipment_id BIGINT NOT NULL,
    actor_id BIGINT NULL,
    action VARCHAR(32) NOT NULL,
    payload_hash CHAR(64) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    payload_json MEDIUMTEXT NOT NULL,
    status VARCHAR(16) NOT NULL,
    message VARCHAR(1000) NULL,
    order_status VARCHAR(32) NULL,
    created_at DATETIME(6) NOT NULL,
    updated_at DATETIME(6) NOT NULL,
    active_order_id BIGINT NULL,
    active_equipment_id BIGINT NULL,
    PRIMARY KEY (request_id),
    UNIQUE KEY uk_scan_active_order (active_order_id),
    UNIQUE KEY uk_scan_active_equipment (active_equipment_id),
    KEY idx_scan_order_created (order_id,created_at),
    CONSTRAINT ck_scan_status CHECK (status IN ('PROCESSING','UNKNOWN','SUCCEEDED','REJECTED')),
    CONSTRAINT ck_scan_exclusion CHECK (
        (status IN ('PROCESSING','UNKNOWN') AND active_order_id IS NOT NULL AND active_equipment_id IS NOT NULL
          AND active_order_id=order_id AND active_equipment_id=equipment_id)
        OR (status IN ('SUCCEEDED','REJECTED') AND active_order_id IS NULL AND active_equipment_id IS NULL)
    )
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='Durable scanner request/evidence and legacy closeout exclusions';

SET NAMES utf8mb4;
CREATE TABLE IF NOT EXISTS `storage_card_order` (
  `id` bigint NOT NULL,
  `order_no` varchar(40) NOT NULL,
  `external_order_no` varchar(100) DEFAULT NULL,
  `business_date` date NOT NULL,
  `platform_id` bigint NOT NULL,
  `platform_name` varchar(100) NOT NULL,
  `platform_merchant_id` bigint NOT NULL,
  `platform_merchant_name` varchar(100) NOT NULL,
  `creator_name_snapshot` varchar(100) NOT NULL,
  `customer_name` varchar(100) DEFAULT NULL,
  `customer_mobile` varchar(32) DEFAULT NULL,
  `customer_address` varchar(1000) DEFAULT NULL,
  `remark` varchar(2000) DEFAULT NULL,
  `sales_amount` decimal(14,3) NOT NULL DEFAULT '0.000',
  `fulfillment_method` varchar(16) NOT NULL,
  `logistics_company_id` bigint DEFAULT NULL,
  `logistics_company_name` varchar(100) DEFAULT NULL,
  `logistics_company_code` varchar(32) DEFAULT NULL,
  `tracking_no` varchar(100) DEFAULT NULL,
  `shipping_cost` decimal(14,3) NOT NULL DEFAULT '0.000',
  `platform_fee_rate` decimal(10,6) DEFAULT NULL,
  `platform_fee_amount` decimal(14,3) DEFAULT NULL,
  `goods_cost_amount` decimal(14,3) DEFAULT NULL,
  `refund_amount` decimal(14,3) NOT NULL DEFAULT '0.000',
  `platform_fee_refund_amount` decimal(14,3) NOT NULL DEFAULT '0.000',
  `returned_goods_cost_amount` decimal(14,3) NOT NULL DEFAULT '0.000',
  `after_sale_cost_amount` decimal(14,3) NOT NULL DEFAULT '0.000',
  `profit_amount` decimal(14,3) DEFAULT NULL,
  `accounting_status` varchar(24) NOT NULL DEFAULT 'PENDING',
  `financial_basis_version` bigint NOT NULL DEFAULT 1,
  `confirmed_basis_version` bigint DEFAULT NULL,
  `accounted_at` datetime DEFAULT NULL,
  `accounted_by` bigint DEFAULT NULL,
  `finance_note` varchar(1000) DEFAULT NULL,
  `version` bigint NOT NULL DEFAULT 1,
  `request_key` varchar(64) NOT NULL,
  `request_payload_hash` char(64) NOT NULL,
  `create_time` datetime NOT NULL DEFAULT CURRENT_TIMESTAMP,
  `create_user` bigint NOT NULL,
  `modify_time` datetime NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
  `modify_user` bigint DEFAULT NULL,
  `delete_status` tinyint(1) NOT NULL DEFAULT 0,
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_sc_order_no` (`order_no`),
  UNIQUE KEY `uk_sc_create_request` (`create_user`,`request_key`),
  UNIQUE KEY `uk_sc_shop_external` (`platform_merchant_id`,`external_order_no`),
  KEY `idx_sc_creator_date` (`create_user`,`delete_status`,`business_date`,`id`),
  KEY `idx_sc_shop_date` (`platform_merchant_id`,`delete_status`,`business_date`,`id`),
  KEY `idx_sc_date` (`delete_status`,`business_date`,`id`),
  KEY `idx_sc_accounting_date` (`delete_status`,`accounting_status`,`business_date`,`id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='存储卡销售订单台账';

CREATE TABLE IF NOT EXISTS `storage_card_order_item` (
  `id` bigint NOT NULL,
  `order_id` bigint NOT NULL,
  `line_no` int NOT NULL,
  `product_name` varchar(200) NOT NULL,
  `specification` varchar(100) DEFAULT NULL,
  `quantity` int NOT NULL,
  `sales_amount` decimal(14,3) NOT NULL,
  `unit_cost` decimal(14,3) DEFAULT NULL,
  `cost_amount` decimal(14,3) DEFAULT NULL,
  `cost_note` varchar(500) DEFAULT NULL,
  `create_time` datetime NOT NULL DEFAULT CURRENT_TIMESTAMP,
  `create_user` bigint DEFAULT NULL,
  `modify_time` datetime NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
  `modify_user` bigint DEFAULT NULL,
  `delete_status` tinyint(1) NOT NULL DEFAULT 0,
  PRIMARY KEY (`id`),
  KEY `idx_sc_item_line` (`order_id`,`line_no`,`delete_status`),
  KEY `idx_sc_item_order` (`order_id`,`delete_status`,`id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='存储卡订单商品明细';

CREATE TABLE IF NOT EXISTS `storage_card_after_sale` (
  `id` bigint NOT NULL,
  `order_id` bigint NOT NULL,
  `item_id` bigint DEFAULT NULL,
  `issue_type` varchar(24) NOT NULL,
  `issue_description` varchar(2000) DEFAULT NULL,
  `return_tracking_no` varchar(100) DEFAULT NULL,
  `refund_amount` decimal(14,3) DEFAULT NULL,
  `platform_fee_refund_amount` decimal(14,3) DEFAULT NULL,
  `returned_goods_cost_amount` decimal(14,3) DEFAULT NULL,
  `extra_cost_amount` decimal(14,3) DEFAULT NULL,
  `verification_status` varchar(24) NOT NULL DEFAULT 'PENDING',
  `verification_note` varchar(1000) DEFAULT NULL,
  `verified_by` bigint DEFAULT NULL,
  `verified_at` datetime DEFAULT NULL,
  `version` bigint NOT NULL DEFAULT 1,
  `create_time` datetime NOT NULL DEFAULT CURRENT_TIMESTAMP,
  `create_user` bigint DEFAULT NULL,
  `modify_time` datetime NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
  `modify_user` bigint DEFAULT NULL,
  `delete_status` tinyint(1) NOT NULL DEFAULT 0,
  PRIMARY KEY (`id`),
  KEY `idx_sc_aftersale_order` (`order_id`,`delete_status`,`verification_status`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='存储卡售后与人工核验';

CREATE TABLE IF NOT EXISTS `storage_card_finance_audit` (
  `id` bigint NOT NULL,
  `order_id` bigint NOT NULL,
  `action` varchar(40) NOT NULL,
  `before_snapshot` json DEFAULT NULL,
  `after_snapshot` json DEFAULT NULL,
  `reason` varchar(1000) DEFAULT NULL,
  `operator_id` bigint NOT NULL,
  `operator_name_snapshot` varchar(100) NOT NULL,
  `created_at` datetime NOT NULL DEFAULT CURRENT_TIMESTAMP,
  PRIMARY KEY (`id`),
  KEY `idx_sc_finance_audit` (`order_id`,`created_at`,`id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='存储卡私有财务核算审计';

SET NAMES utf8mb4;
CREATE TABLE `legacy_history_import_batch` (
  `id` varchar(64) NOT NULL,
  `source_site` varchar(64) NOT NULL,
  `batch_key` varchar(128) NOT NULL,
  `preflight_digest` char(64) NOT NULL,
  `status` varchar(24) NOT NULL,
  `source_order_count` int NOT NULL DEFAULT 0,
  `source_cash_flow_count` int NOT NULL DEFAULT 0,
  `imported_order_count` int NOT NULL DEFAULT 0,
  `imported_cash_flow_count` int NOT NULL DEFAULT 0,
  `report_json` json DEFAULT NULL,
  `created_at` datetime NOT NULL DEFAULT CURRENT_TIMESTAMP,
  `created_by` varchar(128) NOT NULL,
  PRIMARY KEY (`id`), UNIQUE KEY `uk_legacy_history_batch_key` (`source_site`,`batch_key`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

CREATE TABLE `legacy_history_import_mapping` (
  `id` bigint NOT NULL AUTO_INCREMENT,
  `source_site` varchar(64) NOT NULL,
  `source_table` varchar(64) NOT NULL,
  `source_id` varchar(128) NOT NULL,
  `target_table` varchar(64) NOT NULL,
  `target_id` bigint NOT NULL,
  `import_batch_id` varchar(64) NOT NULL,
  `source_hash` char(64) NOT NULL,
  `after_hash` char(64) NOT NULL,
  `source_snapshot` json NOT NULL,
  `after_snapshot` json NOT NULL,
  `created_at` datetime NOT NULL DEFAULT CURRENT_TIMESTAMP,
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_legacy_history_mapping_source` (`source_site`,`source_table`,`source_id`),
  KEY `idx_legacy_history_mapping_target` (`target_table`,`target_id`),
  KEY `idx_legacy_history_mapping_batch` (`import_batch_id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

CREATE TABLE `legacy_history_import_audit` (
  `id` bigint NOT NULL AUTO_INCREMENT,
  `import_batch_id` varchar(64) NOT NULL,
  `source_site` varchar(64) NOT NULL,
  `source_table` varchar(64) NOT NULL,
  `source_id` varchar(128) NOT NULL,
  `action` varchar(24) NOT NULL,
  `detail_json` json NOT NULL,
  `recorded_at` datetime NOT NULL DEFAULT CURRENT_TIMESTAMP,
  PRIMARY KEY (`id`),
  KEY `idx_legacy_history_audit_batch` (`import_batch_id`,`recorded_at`),
  KEY `idx_legacy_history_audit_source` (`source_site`,`source_table`,`source_id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

CREATE TABLE `legacy_history_settlement_archive` (
  `id` bigint NOT NULL AUTO_INCREMENT,
  `source_site` varchar(64) NOT NULL,
  `source_table` varchar(64) NOT NULL,
  `source_id` varchar(128) NOT NULL,
  `source_group_id` varchar(128) DEFAULT NULL,
  `source_group_name` varchar(200) DEFAULT NULL,
  `month` char(7) NOT NULL,
  `status` varchar(32) NOT NULL,
  `settle_time` datetime DEFAULT NULL,
  `result_data` json DEFAULT NULL,
  `missing_detail` tinyint(1) NOT NULL DEFAULT 0,
  `missing_reason` varchar(255) DEFAULT NULL,
  `source_hash` char(64) NOT NULL,
  `import_batch_id` varchar(64) NOT NULL,
  `created_at` datetime NOT NULL DEFAULT CURRENT_TIMESTAMP,
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_legacy_settlement_source` (`source_site`,`source_table`,`source_id`),
  KEY `idx_legacy_settlement_month` (`month`,`source_group_name`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='旧站已结算分账只读历史归档';

SET NAMES utf8mb4;
SET @has_cancelled_at := (
  SELECT COUNT(*) FROM information_schema.COLUMNS
  WHERE TABLE_SCHEMA = DATABASE()
    AND TABLE_NAME = 'rental_order'
    AND COLUMN_NAME = 'cancelled_at'
);
SET @add_cancelled_at_sql := IF(
  @has_cancelled_at = 0,
  'ALTER TABLE rental_order ADD COLUMN cancelled_at DATETIME NULL COMMENT ''订单进入 CANCELLED 状态的时间'' AFTER status',
  'SELECT 1'
);
PREPARE add_cancelled_at_stmt FROM @add_cancelled_at_sql;
EXECUTE add_cancelled_at_stmt;
DEALLOCATE PREPARE add_cancelled_at_stmt;

CREATE TABLE IF NOT EXISTS `cancelled_order_cleanup_history` (
  `rental_order_id` BIGINT NOT NULL COMMENT '原租赁订单ID',
  `order_no` VARCHAR(50) NOT NULL COMMENT '订单号快照',
  `equipment_sn` VARCHAR(100) DEFAULT NULL COMMENT '设备SN快照',
  `equipment_name` VARCHAR(100) DEFAULT NULL COMMENT '设备名称快照',
  `customer_name` VARCHAR(50) DEFAULT NULL COMMENT '客户姓名快照',
  `start_date` DATE DEFAULT NULL COMMENT '租赁开始日期',
  `end_date` DATE DEFAULT NULL COMMENT '租赁结束日期',
  `rental_days` INT DEFAULT NULL COMMENT '租赁天数',
  `original_create_user` BIGINT DEFAULT NULL COMMENT '原订单创建人',
  `cancelled_at` DATETIME DEFAULT NULL COMMENT '取消时间',
  `deleted_at` DATETIME NOT NULL COMMENT '逻辑删除时间',
  `task_batch` VARCHAR(64) NOT NULL COMMENT '清理任务批次',
  `cleanup_type` VARCHAR(20) NOT NULL COMMENT 'FIRST_DEPLOY/SCHEDULED',
  PRIMARY KEY (`rental_order_id`),
  KEY `idx_cleanup_history_deleted_at` (`deleted_at`),
  KEY `idx_cleanup_history_order_no` (`order_no`),
  KEY `idx_cleanup_history_create_user` (`original_create_user`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='已取消租赁订单逻辑删除历史';

UPDATE rental_order
SET cancelled_at = COALESCE(modify_time, create_time, NOW())
WHERE status = 'CANCELLED' AND cancelled_at IS NULL;

SET @first_deploy_deleted_at := NOW();
SET @first_deploy_batch := CONCAT('FIRST_DEPLOY_', DATE_FORMAT(@first_deploy_deleted_at, '%Y%m%d%H%i%s'));

START TRANSACTION;
INSERT INTO cancelled_order_cleanup_history (
  rental_order_id, order_no, equipment_sn, equipment_name, customer_name,
  start_date, end_date, rental_days, original_create_user, cancelled_at,
  deleted_at, task_batch, cleanup_type
)
SELECT
  id, order_no, equipment_sn, equipment_name, customer_name,
  start_date, end_date, rental_days, create_user,
  COALESCE(cancelled_at, modify_time, create_time, @first_deploy_deleted_at),
  @first_deploy_deleted_at, @first_deploy_batch, 'FIRST_DEPLOY'
FROM rental_order
WHERE status = 'CANCELLED' AND delete_status = 0;

UPDATE rental_order
SET delete_status = 1, modify_time = @first_deploy_deleted_at
WHERE status = 'CANCELLED' AND delete_status = 0;
COMMIT;

SET NAMES utf8mb4;
DELIMITER $$

DROP PROCEDURE IF EXISTS add_xianguanjia_module$$
CREATE PROCEDURE add_xianguanjia_module()
BEGIN

  IF NOT EXISTS (
    SELECT 1 FROM information_schema.tables
    WHERE table_schema = DATABASE() AND table_name = 'xianguanjia_account'
  ) THEN
    CREATE TABLE `xianguanjia_account` (
      `id` bigint NOT NULL,
      `platform_merchant_id` bigint DEFAULT NULL COMMENT '关联运营商户ID',
      `name` varchar(64) NOT NULL COMMENT '运营商户名称冗余快照',
      `app_key_ciphertext` varchar(255) DEFAULT NULL COMMENT '闲管家 AppKey 密文',
      `app_secret_ciphertext` varchar(255) DEFAULT NULL COMMENT '闲管家 AppSecret 密文',
      `merchant_id` varchar(64) DEFAULT NULL COMMENT '商务对接模式下的商家ID，未开通留空',
      `enabled` tinyint(1) NOT NULL DEFAULT 1 COMMENT '是否启用',
      `sync_enabled` tinyint(1) NOT NULL DEFAULT 0 COMMENT '是否加入定时同步轮询',
      `auto_sync_rental_enabled` tinyint(1) NOT NULL DEFAULT 0 COMMENT '遗留兼容字段，固定关闭；ERP转单必须人工确认',
      `last_sync_time` datetime DEFAULT NULL,
      `last_sync_success` tinyint(1) DEFAULT NULL,
      `last_sync_message` varchar(500) DEFAULT NULL,
      `create_time` datetime DEFAULT NULL,
      `create_user` bigint DEFAULT NULL,
      `modify_time` datetime DEFAULT NULL,
      `modify_user` bigint DEFAULT NULL,
      `delete_status` tinyint(1) NOT NULL DEFAULT 0,
      `active_platform_merchant_id` bigint GENERATED ALWAYS AS (CASE WHEN `delete_status`=0 AND `enabled`=1 THEN `platform_merchant_id` ELSE NULL END) STORED,
      PRIMARY KEY (`id`),
      UNIQUE KEY `uk_xianguanjia_account_active_merchant` (`active_platform_merchant_id`),
      KEY `idx_xianguanjia_account_merchant` (`platform_merchant_id`),
      KEY `idx_xgj_account_status` (`enabled`, `delete_status`)
    ) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='闲管家店铺账号';
  END IF;

  IF NOT EXISTS (
    SELECT 1 FROM information_schema.tables
    WHERE table_schema = DATABASE() AND table_name = 'xianguanjia_order'
  ) THEN
    CREATE TABLE `xianguanjia_order` (
      `id` bigint NOT NULL,
      `order_no` varchar(64) NOT NULL COMMENT '闲管家订单号',
      `account_id` bigint DEFAULT NULL COMMENT '所属店铺账号ID',
      `account_name` varchar(64) DEFAULT NULL COMMENT '所属店铺账号名称（冗余）',

      `order_status` int DEFAULT NULL,
      `order_time` datetime DEFAULT NULL,
      `total_amount` decimal(10,2) DEFAULT NULL,
      `pay_amount` decimal(10,2) DEFAULT NULL,
      `pay_time` datetime DEFAULT NULL,
      `refund_status` int DEFAULT NULL,
      `receiver_name` varchar(64) DEFAULT NULL,
      `receiver_mobile` varchar(32) DEFAULT NULL,
      `receiver_address` varchar(500) DEFAULT NULL,
      `buyer_eid` varchar(64) DEFAULT NULL,
      `buyer_nick` varchar(128) DEFAULT NULL COMMENT '闲鱼买家昵称',
      `seller_eid` varchar(64) DEFAULT NULL,
      `seller_name` varchar(64) DEFAULT NULL,

      `item_id` varchar(64) DEFAULT NULL,
      `outer_id` varchar(64) DEFAULT NULL,
      `sku_text` varchar(255) DEFAULT NULL,
      `title` varchar(255) DEFAULT NULL,
      `cover_image_url` varchar(500) DEFAULT NULL,

      `outbound_express_code` varchar(32) DEFAULT NULL,
      `outbound_express_name` varchar(64) DEFAULT NULL,
      `outbound_waybill_no` varchar(64) DEFAULT NULL,
      `outbound_ship_time` datetime DEFAULT NULL,

      `lease_start_time` datetime DEFAULT NULL,
      `lease_end_time` datetime DEFAULT NULL,
      `lease_days` int DEFAULT NULL,
      `lease_term_type` int DEFAULT NULL,
      `paid_deposit_amount_cent` bigint DEFAULT NULL,
      `free_pledge_amount_cent` bigint DEFAULT NULL,
      `pledge_out_id` varchar(64) DEFAULT NULL,
      `lease_order_status` int DEFAULT NULL,

      `return_express_name` varchar(64) DEFAULT NULL,
      `return_waybill_no` varchar(64) DEFAULT NULL,
      `return_ship_time` datetime DEFAULT NULL,
      `return_received_time` datetime DEFAULT NULL,

      `inspection_status` varchar(32) DEFAULT NULL,
      `inspection_result` tinyint(1) DEFAULT NULL,
      `inspection_text` varchar(500) DEFAULT NULL,
      `inspection_image_ids` varchar(1000) DEFAULT NULL,
      `deduct_fee_item_problem_cent` bigint DEFAULT NULL,
      `deduct_fee_over_time_cent` bigint DEFAULT NULL,
      `inspection_time` datetime DEFAULT NULL,

      `return_remind_status` varchar(32) DEFAULT NULL,
      `return_remind_channel` varchar(32) DEFAULT NULL,
      `return_remind_count` int DEFAULT NULL,
      `last_return_remind_time` datetime DEFAULT NULL,

      `rental_order_id` bigint DEFAULT NULL COMMENT '关联的ERP租赁订单ID',
      `raw_payload` mediumtext,
      `last_sync_time` datetime DEFAULT NULL,

      `create_time` datetime DEFAULT NULL,
      `create_user` bigint DEFAULT NULL,
      `modify_time` datetime DEFAULT NULL,
      `modify_user` bigint DEFAULT NULL,
      `delete_status` tinyint(1) NOT NULL DEFAULT 0,
      PRIMARY KEY (`id`),
      UNIQUE KEY `uk_xgj_order_no` (`order_no`),
      UNIQUE KEY `uk_xgj_rental_order_id` (`rental_order_id`),
      KEY `idx_xgj_order_account` (`account_id`)
    ) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='闲管家订单快照';
  END IF;


  IF NOT EXISTS (
    SELECT 1 FROM information_schema.columns
    WHERE table_schema = DATABASE() AND table_name = 'rental_order' AND column_name = 'source_shop_name'
  ) THEN
    ALTER TABLE `rental_order`
      ADD COLUMN `source_shop_name` varchar(64) DEFAULT NULL COMMENT '来源店铺（闲管家/闲鱼多店铺场景下标识具体哪家店）';
  END IF;

  IF NOT EXISTS (
    SELECT 1 FROM information_schema.columns
    WHERE table_schema = DATABASE() AND table_name = 'rental_order' AND column_name = 'xianyu_buyer_nick'
  ) THEN
    ALTER TABLE `rental_order`
      ADD COLUMN `xianyu_buyer_nick` varchar(128) DEFAULT NULL COMMENT '闲鱼买家昵称';
  END IF;
END$$

CALL add_xianguanjia_module()$$
DROP PROCEDURE add_xianguanjia_module$$

DELIMITER ;

SET NAMES utf8mb4;
DELIMITER $$

DROP PROCEDURE IF EXISTS add_xianguanjia_sender_address$$
CREATE PROCEDURE add_xianguanjia_sender_address()
BEGIN
  IF NOT EXISTS (
    SELECT 1 FROM information_schema.tables
    WHERE table_schema = DATABASE() AND table_name = 'xianguanjia_sender_address'
  ) THEN
    CREATE TABLE `xianguanjia_sender_address` (
      `id` bigint NOT NULL,
      `account_id` bigint NOT NULL COMMENT '归属闲管家店铺ID（一个店铺可以有多个发货地址）',
      `label` varchar(50) NOT NULL COMMENT '备注名，比如"广州仓"/"北京仓"，方便下拉里认',
      `contact_name` varchar(50) NOT NULL COMMENT '寄件人姓名',
      `contact_mobile` varchar(20) NOT NULL COMMENT '寄件人手机号',
      `prov_name` varchar(50) NOT NULL COMMENT '寄件省份，如：广东省',
      `city_name` varchar(50) NOT NULL COMMENT '寄件城市，如：深圳市',
      `area_name` varchar(50) NOT NULL COMMENT '寄件区县，如：南山区',
      `address` varchar(255) NOT NULL COMMENT '寄件详细地址',
      `is_default` tinyint(1) NOT NULL DEFAULT 0 COMMENT '是否该店铺的默认发货地址（同店铺内只有一个）',
      `sort` int NOT NULL DEFAULT 0,
      `enabled` tinyint(1) NOT NULL DEFAULT 1,
      `create_time` datetime DEFAULT NULL,
      `create_user` bigint DEFAULT NULL,
      `modify_time` datetime DEFAULT NULL,
      `modify_user` bigint DEFAULT NULL,
      `delete_status` tinyint(1) NOT NULL DEFAULT 0,
      PRIMARY KEY (`id`),
      KEY `idx_xgj_sender_addr_account` (`account_id`, `delete_status`, `enabled`)
    ) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='闲管家发货地址库（按店铺维护，可多个）';
  END IF;
END$$

CALL add_xianguanjia_sender_address()$$
DROP PROCEDURE add_xianguanjia_sender_address$$

DELIMITER ;

SET NAMES utf8mb4;
SET @customer_address_exists := (
  SELECT COUNT(*)
  FROM information_schema.columns
  WHERE table_schema = DATABASE()
    AND table_name = 'rental_order'
    AND column_name = 'customer_address'
);
SET @customer_address_ddl := IF(
  @customer_address_exists = 0,
  'ALTER TABLE rental_order ADD COLUMN customer_address VARCHAR(300) DEFAULT NULL COMMENT ''客户收货地址'' AFTER customer_id_card',
  'SELECT 1'
);
PREPARE customer_address_stmt FROM @customer_address_ddl;
EXECUTE customer_address_stmt;
DEALLOCATE PREPARE customer_address_stmt;

SET NAMES utf8mb4;
SET @equipment_purchaser_exists := (
  SELECT COUNT(*)
  FROM information_schema.columns
  WHERE table_schema = DATABASE()
    AND table_name = 'eq_equipment'
    AND column_name = 'purchaser'
);
SET @equipment_purchaser_ddl := IF(
  @equipment_purchaser_exists = 0,
  'ALTER TABLE `eq_equipment` ADD COLUMN `purchaser` VARCHAR(128) DEFAULT NULL COMMENT ''购买方（仅档案信息，不参与计算）'' AFTER `price`',
  'SELECT 1'
);
PREPARE equipment_purchaser_stmt FROM @equipment_purchaser_ddl;
EXECUTE equipment_purchaser_stmt;
DEALLOCATE PREPARE equipment_purchaser_stmt;

SET NAMES utf8mb4;
DELIMITER $$

DROP PROCEDURE IF EXISTS migrate_rental_order_active_order_no $$
CREATE PROCEDURE migrate_rental_order_active_order_no()
BEGIN
    DECLARE active_duplicates INT DEFAULT 0;
    DECLARE too_long INT DEFAULT 0;
    DECLARE has_generated_column INT DEFAULT 0;
    DECLARE has_active_unique INT DEFAULT 0;
    DECLARE legacy_index_name VARCHAR(128) DEFAULT NULL;

    SELECT COUNT(*) INTO active_duplicates
      FROM (
        SELECT order_no
          FROM rental_order
         WHERE delete_status = 0
         GROUP BY order_no
        HAVING COUNT(*) > 1
      ) duplicate_active_orders;
    IF active_duplicates > 0 THEN
        SIGNAL SQLSTATE '45000'
          SET MESSAGE_TEXT = 'migration aborted: duplicate active rental_order.order_no exists';
    END IF;

    SELECT COUNT(*) INTO too_long
      FROM rental_order
     WHERE CHAR_LENGTH(order_no) > 64;
    IF too_long > 0 THEN
        SIGNAL SQLSTATE '45000'
          SET MESSAGE_TEXT = 'migration aborted: rental_order.order_no exceeds active_order_no length';
    END IF;

    SELECT COUNT(*) INTO has_generated_column
      FROM information_schema.columns
     WHERE table_schema = DATABASE()
       AND table_name = 'rental_order'
       AND column_name = 'active_order_no';
    IF has_generated_column = 0 THEN
        ALTER TABLE rental_order
          ADD COLUMN active_order_no varchar(64)
            GENERATED ALWAYS AS (CASE WHEN delete_status = 0 THEN order_no ELSE NULL END) STORED
            COMMENT '仅有效租赁订单参与唯一约束的订单号';
    END IF;

    SELECT COUNT(*) INTO has_active_unique
      FROM information_schema.statistics
     WHERE table_schema = DATABASE()
       AND table_name = 'rental_order'
       AND index_name = 'uk_rental_order_active_order_no'
       AND non_unique = 0;
    IF has_active_unique = 0 THEN
        ALTER TABLE rental_order
          ADD UNIQUE KEY uk_rental_order_active_order_no (active_order_no);
    END IF;

    SELECT index_name INTO legacy_index_name
      FROM information_schema.statistics
     WHERE table_schema = DATABASE()
       AND table_name = 'rental_order'
       AND index_name <> 'PRIMARY'
       AND non_unique = 0
     GROUP BY index_name
    HAVING COUNT(*) = 1
       AND MAX(column_name) = 'order_no'
     LIMIT 1;
    IF legacy_index_name IS NOT NULL THEN
        SET @drop_legacy_order_no_index = CONCAT(
          'ALTER TABLE rental_order DROP INDEX `',
          REPLACE(legacy_index_name, '`', '``'), '`');
        PREPARE drop_legacy_order_no_index_stmt FROM @drop_legacy_order_no_index;
        EXECUTE drop_legacy_order_no_index_stmt;
        DEALLOCATE PREPARE drop_legacy_order_no_index_stmt;
    END IF;
END $$

CALL migrate_rental_order_active_order_no() $$
DROP PROCEDURE migrate_rental_order_active_order_no $$
DELIMITER ;

SET NAMES utf8mb4;
CREATE TABLE IF NOT EXISTS integration_sync_health (
  id bigint NOT NULL,
  module varchar(32) NOT NULL,
  account_key bigint NOT NULL DEFAULT 0,
  trigger_type varchar(16) NOT NULL,
  status varchar(16) NOT NULL,
  global_enabled tinyint(1) NOT NULL DEFAULT 0,
  account_enabled tinyint(1) NOT NULL DEFAULT 0,
  account_sync_enabled tinyint(1) NOT NULL DEFAULT 0,
  scheduled_time datetime NULL,
  started_time datetime NULL,
  finished_time datetime NULL,
  duration_ms bigint NULL,
  error_summary varchar(500) NULL,
  create_time datetime NULL DEFAULT CURRENT_TIMESTAMP,
  create_user bigint NULL,
  modify_time datetime NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
  modify_user bigint NULL,
  delete_status tinyint(1) NOT NULL DEFAULT 0,
  PRIMARY KEY (id),
  UNIQUE KEY uk_integration_sync_health_module_account (module, account_key),
  KEY idx_integration_sync_health_finished (finished_time)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='External integration automatic sync health heartbeat';

SET NAMES utf8mb4;
DELIMITER $$
DROP PROCEDURE IF EXISTS add_niuniu_detail_profile $$
CREATE PROCEDURE add_niuniu_detail_profile()
BEGIN
  DECLARE n INT DEFAULT 0;
  SELECT COUNT(*) INTO n FROM information_schema.columns WHERE table_schema=DATABASE() AND table_name='niuniu_order_snapshot' AND column_name='customer_mobile';
  IF n=0 THEN ALTER TABLE niuniu_order_snapshot ADD COLUMN customer_mobile VARCHAR(32) NULL COMMENT '牛牛详情完整手机号' AFTER customer_gender; END IF;
  SELECT COUNT(*) INTO n FROM information_schema.columns WHERE table_schema=DATABASE() AND table_name='niuniu_order_snapshot' AND column_name='customer_alipay_mobile';
  IF n=0 THEN ALTER TABLE niuniu_order_snapshot ADD COLUMN customer_alipay_mobile VARCHAR(32) NULL COMMENT '牛牛详情完整支付宝手机号' AFTER customer_mobile; END IF;
  SELECT COUNT(*) INTO n FROM information_schema.columns WHERE table_schema=DATABASE() AND table_name='niuniu_order_snapshot' AND column_name='customer_id_card';
  IF n=0 THEN ALTER TABLE niuniu_order_snapshot ADD COLUMN customer_id_card VARCHAR(40) NULL COMMENT '牛牛详情身份证' AFTER customer_alipay_mobile; END IF;
  SELECT COUNT(*) INTO n FROM information_schema.columns WHERE table_schema=DATABASE() AND table_name='niuniu_order_snapshot' AND column_name='receiver_name';
  IF n=0 THEN ALTER TABLE niuniu_order_snapshot ADD COLUMN receiver_name VARCHAR(80) NULL COMMENT '收件人' AFTER customer_id_card; END IF;
  SELECT COUNT(*) INTO n FROM information_schema.columns WHERE table_schema=DATABASE() AND table_name='niuniu_order_snapshot' AND column_name='receiver_mobile';
  IF n=0 THEN ALTER TABLE niuniu_order_snapshot ADD COLUMN receiver_mobile VARCHAR(32) NULL COMMENT '收件电话' AFTER receiver_name; END IF;
  SELECT COUNT(*) INTO n FROM information_schema.columns WHERE table_schema=DATABASE() AND table_name='niuniu_order_snapshot' AND column_name='receiver_address';
  IF n=0 THEN ALTER TABLE niuniu_order_snapshot ADD COLUMN receiver_address VARCHAR(500) NULL COMMENT '收货地址' AFTER receiver_mobile; END IF;
  SELECT COUNT(*) INTO n FROM information_schema.columns WHERE table_schema=DATABASE() AND table_name='niuniu_order_snapshot' AND column_name='detail_sync_time';
  IF n=0 THEN ALTER TABLE niuniu_order_snapshot ADD COLUMN detail_sync_time DATETIME NULL COMMENT '详情同步时间' AFTER receiver_address; END IF;
  SELECT COUNT(*) INTO n FROM information_schema.columns WHERE table_schema=DATABASE() AND table_name='niuniu_order_snapshot' AND column_name='detail_sync_status';
  IF n=0 THEN ALTER TABLE niuniu_order_snapshot ADD COLUMN detail_sync_status VARCHAR(20) NULL COMMENT '详情同步状态' AFTER detail_sync_time; END IF;
  SELECT COUNT(*) INTO n FROM information_schema.columns WHERE table_schema=DATABASE() AND table_name='niuniu_order_snapshot' AND column_name='detail_sync_error';
  IF n=0 THEN ALTER TABLE niuniu_order_snapshot ADD COLUMN detail_sync_error VARCHAR(500) NULL COMMENT '详情同步错误摘要' AFTER detail_sync_status; END IF;
  SELECT COUNT(*) INTO n FROM information_schema.statistics WHERE table_schema=DATABASE() AND table_name='niuniu_order_snapshot' AND index_name='idx_niuniu_detail_sync';
  IF n=0 THEN ALTER TABLE niuniu_order_snapshot ADD KEY idx_niuniu_detail_sync(niuniu_account_id,detail_sync_time); END IF;
END $$
CALL add_niuniu_detail_profile() $$
DROP PROCEDURE add_niuniu_detail_profile $$
DELIMITER ;

SET NAMES utf8mb4;
DELIMITER $$
DROP PROCEDURE IF EXISTS add_platform_merchant_shop_avatar $$
CREATE PROCEDURE add_platform_merchant_shop_avatar()
BEGIN
  DECLARE n INT DEFAULT 0;
  SELECT COUNT(*) INTO n FROM information_schema.columns
   WHERE table_schema=DATABASE() AND table_name='platform_merchant' AND column_name='shop_avatar_url';
  IF n=0 THEN
    ALTER TABLE platform_merchant
      ADD COLUMN shop_avatar_url VARCHAR(500) NULL COMMENT '店铺头像URL，由闲鱼卖家Cookie身份检测刷新' AFTER name;
  END IF;
END $$
CALL add_platform_merchant_shop_avatar() $$
DROP PROCEDURE add_platform_merchant_shop_avatar $$
DELIMITER ;

SET NAMES utf8mb4;
SET @xgj_source_update_column_exists := (
  SELECT COUNT(*) FROM information_schema.COLUMNS
  WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'xianguanjia_order' AND COLUMN_NAME = 'source_update_time'
);
SET @xgj_source_update_add_sql := IF(
  @xgj_source_update_column_exists = 0,
  'ALTER TABLE xianguanjia_order ADD COLUMN source_update_time datetime NULL COMMENT ''闲管家列表 update_time（秒级）'' AFTER raw_payload',
  'SELECT 1'
);
PREPARE xgj_source_update_add_stmt FROM @xgj_source_update_add_sql;
EXECUTE xgj_source_update_add_stmt;
DEALLOCATE PREPARE xgj_source_update_add_stmt;

UPDATE xianguanjia_order
SET source_update_time = FROM_UNIXTIME(CAST(JSON_UNQUOTE(JSON_EXTRACT(raw_payload, '$.update_time')) AS UNSIGNED))
WHERE source_update_time IS NULL
  AND raw_payload IS NOT NULL
  AND JSON_VALID(raw_payload)
  AND JSON_UNQUOTE(JSON_EXTRACT(raw_payload, '$.update_time')) REGEXP '^[0-9]{10}$';

SET @xgj_source_update_index_exists := (
  SELECT COUNT(*) FROM information_schema.STATISTICS
  WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'xianguanjia_order' AND INDEX_NAME = 'idx_xgj_source_update_sort'
);
SET @xgj_source_update_index_sql := IF(
  @xgj_source_update_index_exists = 0,
  'ALTER TABLE xianguanjia_order ADD KEY idx_xgj_source_update_sort (source_update_time, order_time, id)',
  'SELECT 1'
);
PREPARE xgj_source_update_index_stmt FROM @xgj_source_update_index_sql;
EXECUTE xgj_source_update_index_stmt;
DEALLOCATE PREPARE xgj_source_update_index_stmt;

SET NAMES utf8mb4;
DELIMITER $$

DROP PROCEDURE IF EXISTS add_xianyu_seller_amount_breakdown_column$$
CREATE PROCEDURE add_xianyu_seller_amount_breakdown_column(
    IN column_name_value VARCHAR(64),
    IN column_definition VARCHAR(512)
)
BEGIN
  IF NOT EXISTS (
    SELECT 1 FROM information_schema.columns
    WHERE table_schema = DATABASE()
      AND table_name = 'xianyu_seller_order'
      AND column_name = column_name_value
  ) THEN
    SET @ddl = CONCAT('ALTER TABLE `xianyu_seller_order` ADD COLUMN `',
                      column_name_value, '` ', column_definition);
    PREPARE statement_to_run FROM @ddl;
    EXECUTE statement_to_run;
    DEALLOCATE PREPARE statement_to_run;
  END IF;
END$$

CALL add_xianyu_seller_amount_breakdown_column(
  'rental_amount', 'DECIMAL(12,2) NULL COMMENT ''上游可验证租金；仅此字段可转入租赁订单'' AFTER `amount`')$$
CALL add_xianyu_seller_amount_breakdown_column(
  'shipping_fee', 'DECIMAL(12,2) NULL COMMENT ''客户支付的上游可验证运费'' AFTER `rental_amount`')$$
CALL add_xianyu_seller_amount_breakdown_column(
  'amount_breakdown_status', 'VARCHAR(32) NULL COMMENT ''VERIFIED / UNRESOLVED'' AFTER `shipping_fee`')$$
CALL add_xianyu_seller_amount_breakdown_column(
  'amount_breakdown_message', 'VARCHAR(255) NULL COMMENT ''金额拆分来源或待核对原因'' AFTER `amount_breakdown_status`')$$

DROP PROCEDURE add_xianyu_seller_amount_breakdown_column$$
DELIMITER ;

SET NAMES utf8mb4;
SET NAMES utf8mb4;

CREATE TABLE IF NOT EXISTS `sf_sender_address` (
  `id` BIGINT NOT NULL,
  `user_id` BIGINT NOT NULL COMMENT '订单所属用户ID',
  `contact_name` VARCHAR(50) NOT NULL,
  `contact_mobile` VARCHAR(30) NOT NULL,
  `province` VARCHAR(50) NOT NULL,
  `city` VARCHAR(50) NOT NULL,
  `district` VARCHAR(50) NOT NULL,
  `address` VARCHAR(255) NOT NULL,
  `create_time` DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
  `create_user` BIGINT NULL,
  `modify_time` DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
  `modify_user` BIGINT NULL,
  `delete_status` TINYINT(1) NOT NULL DEFAULT 0,
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_sf_sender_address_user` (`user_id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='顺丰默认寄件地址';

CREATE TABLE IF NOT EXISTS `sf_shipment` (
  `id` BIGINT NOT NULL,
  `rental_order_id` BIGINT NOT NULL,
  `sf_order_id` VARCHAR(64) NOT NULL COMMENT '顺丰客户订单号，取消后不复用',
  `environment` VARCHAR(10) NOT NULL,
  `status` VARCHAR(30) NOT NULL,
  `request_hash` CHAR(64) NOT NULL,
  `sender_snapshot_json` JSON NOT NULL,
  `receiver_snapshot_json` JSON NOT NULL,
  `request_payload_json` JSON NOT NULL,
  `response_payload_json` JSON NULL,
  `waybill_no` VARCHAR(30) NULL,
  `filter_result` INT NULL,
  `tracking_fill_status` VARCHAR(20) NOT NULL DEFAULT 'PENDING',
  `error_code` VARCHAR(50) NULL,
  `error_message` VARCHAR(500) NULL,
  `pay_method` INT NOT NULL DEFAULT 1,
  `express_type_id` INT NOT NULL,
  `weight_kg` DECIMAL(10,3) NOT NULL,
  `insured_value` DECIMAL(12,2) NULL,
  `pickup_start_time` DATETIME NOT NULL,
  `pickup_end_time` DATETIME NOT NULL,
  `submitted_at` DATETIME NULL,
  `resolved_at` DATETIME NULL,
  `cancelled_at` DATETIME NULL,
  `verify_attempts` INT NOT NULL DEFAULT 0,
  `create_time` DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
  `create_user` BIGINT NULL,
  `modify_time` DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
  `modify_user` BIGINT NULL,
  `delete_status` TINYINT(1) NOT NULL DEFAULT 0,
  `active_rental_order_id` BIGINT GENERATED ALWAYS AS (
    CASE WHEN `delete_status` = 0 AND `status` IN
      ('RESERVED','SUBMITTING','VERIFYING','CREATED','PENDING_REVIEW','CANCEL_PENDING','CANCEL_UNKNOWN','CANCEL_FAILED','MANUAL_REVIEW')
    THEN `rental_order_id` ELSE NULL END
  ) STORED,
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_sf_shipment_order_id` (`sf_order_id`),
  UNIQUE KEY `uk_sf_shipment_active_rental_order` (`active_rental_order_id`),
  KEY `idx_sf_shipment_rental_order` (`rental_order_id`, `create_time`),
  KEY `idx_sf_shipment_reconcile` (`status`, `modify_time`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='顺丰寄件全生命周期记录';

SET NAMES utf8mb4;
SET NAMES utf8mb4;

CREATE TABLE IF NOT EXISTS `sf_waybill_fee_query` (
  `id` BIGINT NOT NULL,
  `rental_order_id` BIGINT NOT NULL,
  `waybill_no` VARCHAR(30) NOT NULL,
  `environment` VARCHAR(10) NOT NULL,
  `sf_order_id` VARCHAR(64) NULL,
  `sender_payment_confirmed` TINYINT(1) NOT NULL DEFAULT 0,
  `status` VARCHAR(30) NOT NULL,
  `query_count` INT NOT NULL DEFAULT 0,
  `first_queued_at` DATETIME NOT NULL,
  `last_attempt_at` DATETIME NULL,
  `next_query_at` DATETIME NULL,
  `delivered_observed_at` DATETIME NULL,
  `last_response_json` JSON NULL,
  `fee_details_json` JSON NULL,
  `calculated_amount` DECIMAL(12,2) NULL,
  `error_code` VARCHAR(50) NULL,
  `error_message` VARCHAR(500) NULL,
  `applied_at` DATETIME NULL,
  `create_time` DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
  `create_user` BIGINT NULL,
  `modify_time` DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
  `modify_user` BIGINT NULL,
  `delete_status` TINYINT(1) NOT NULL DEFAULT 0,
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_sf_fee_query_order_waybill_env` (`rental_order_id`,`waybill_no`,`environment`),
  KEY `idx_sf_fee_query_due` (`status`,`next_query_at`,`id`),
  KEY `idx_sf_fee_query_order` (`rental_order_id`,`create_time`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='顺丰运单费用查询及成本回填状态';

CREATE TABLE IF NOT EXISTS `sf_fee_sync_control` (
  `id` BIGINT NOT NULL,
  `control_key` VARCHAR(50) NOT NULL,
  `permission_circuit_open` TINYINT(1) NOT NULL DEFAULT 0,
  `last_error_code` VARCHAR(50) NULL,
  `last_error_message` VARCHAR(500) NULL,
  `create_time` DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
  `create_user` BIGINT NULL,
  `modify_time` DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
  `modify_user` BIGINT NULL,
  `delete_status` TINYINT(1) NOT NULL DEFAULT 0,
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_sf_fee_sync_control_key` (`control_key`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='顺丰费用查询持久化熔断开关';

INSERT INTO `sf_fee_sync_control` (`id`,`control_key`,`permission_circuit_open`,`delete_status`)
VALUES (202609120000000031, 'WAYBILL_FEE', 0, 0)
ON DUPLICATE KEY UPDATE `control_key`=VALUES(`control_key`);

CREATE TABLE IF NOT EXISTS `sf_fee_sync_run` (
  `id` BIGINT NOT NULL,
  `run_id` CHAR(36) NOT NULL,
  `status` VARCHAR(30) NOT NULL,
  `scanned_count` INT NOT NULL DEFAULT 0,
  `queried_count` INT NOT NULL DEFAULT 0,
  `applied_count` INT NOT NULL DEFAULT 0,
  `retry_count` INT NOT NULL DEFAULT 0,
  `manual_review_count` INT NOT NULL DEFAULT 0,
  `skipped_count` INT NOT NULL DEFAULT 0,
  `permission_denied_count` INT NOT NULL DEFAULT 0,
  `error_message` VARCHAR(500) NULL,
  `started_at` DATETIME NOT NULL,
  `finished_at` DATETIME NULL,
  `create_time` DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
  `create_user` BIGINT NULL,
  `modify_time` DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
  `modify_user` BIGINT NULL,
  `delete_status` TINYINT(1) NOT NULL DEFAULT 0,
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_sf_fee_sync_run_id` (`run_id`),
  KEY `idx_sf_fee_sync_run_status` (`status`,`started_at`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='顺丰费用补齐批次';

CREATE TABLE IF NOT EXISTS `sf_fee_sync_change` (
  `id` BIGINT NOT NULL,
  `run_id` CHAR(36) NOT NULL,
  `rental_order_id` BIGINT NOT NULL,
  `fee_query_id` BIGINT NOT NULL,
  `before_send_cost` DECIMAL(12,2) NULL,
  `before_order_profit` DECIMAL(12,2) NULL,
  `after_send_cost` DECIMAL(12,2) NOT NULL,
  `after_order_profit` DECIMAL(12,2) NULL,
  `restored_at` DATETIME NULL,
  `create_time` DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
  `create_user` BIGINT NULL,
  `modify_time` DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
  `modify_user` BIGINT NULL,
  `delete_status` TINYINT(1) NOT NULL DEFAULT 0,
  PRIMARY KEY (`id`),
  KEY `idx_sf_fee_change_run` (`run_id`,`restored_at`,`id`),
  KEY `idx_sf_fee_change_order` (`rental_order_id`,`id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='顺丰费用补齐回填前后镜像';

SET NAMES utf8mb4;
CREATE TABLE IF NOT EXISTS equipment_status_batch_run (
  run_id varchar(64) NOT NULL,
  action varchar(32) NOT NULL,
  manifest_sha256 char(64) NOT NULL,
  baseline_sha256 char(64) NOT NULL,
  target_count int NOT NULL,
  modified_count int NOT NULL DEFAULT 0,
  status varchar(32) NOT NULL,
  created_at datetime NOT NULL DEFAULT CURRENT_TIMESTAMP,
  rolled_back_at datetime DEFAULT NULL,
  PRIMARY KEY (run_id),
  KEY idx_equipment_status_batch_run_created (created_at)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='设备状态批次审计运行记录';

CREATE TABLE IF NOT EXISTS equipment_status_batch_item (
  run_id varchar(64) NOT NULL,
  equipment_id bigint NOT NULL,
  expected_sn varchar(100) NOT NULL,
  expected_name varchar(255) NOT NULL,
  before_status varchar(32) NOT NULL,
  after_status varchar(32) NOT NULL,
  before_json json NOT NULL,
  after_json json NOT NULL,
  before_checksum char(64) NOT NULL,
  after_checksum char(64) NOT NULL,
  rolled_back_at datetime DEFAULT NULL,
  PRIMARY KEY (run_id, equipment_id),
  KEY idx_equipment_status_batch_item_equipment (equipment_id),
  CONSTRAINT fk_equipment_status_batch_item_run FOREIGN KEY (run_id)
    REFERENCES equipment_status_batch_run (run_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='设备状态批次审计明细';

SET NAMES utf8mb4;
CREATE TABLE IF NOT EXISTS `logistics_bill_batch` (
  `id` bigint NOT NULL,
  `batch_no` varchar(64) NOT NULL,
  `carrier_code` varchar(32) NOT NULL,
  `source_type` varchar(32) NOT NULL,
  `original_file_name` varchar(255) NOT NULL,
  `file_sha256` char(64) NOT NULL,
  `statement_start_date` date DEFAULT NULL,
  `statement_end_date` date DEFAULT NULL,
  `status` varchar(32) NOT NULL,
  `total_count` int NOT NULL DEFAULT 0,
  `eligible_count` int NOT NULL DEFAULT 0,
  `unmatched_count` int NOT NULL DEFAULT 0,
  `conflict_count` int NOT NULL DEFAULT 0,
  `excluded_count` int NOT NULL DEFAULT 0,
  `applied_count` int NOT NULL DEFAULT 0,
  `manual_review_count` int NOT NULL DEFAULT 0,
  `total_amount` decimal(12,2) NOT NULL DEFAULT 0.00,
  `applied_at` datetime DEFAULT NULL,
  `rolled_back_at` datetime DEFAULT NULL,
  `create_time` datetime DEFAULT NULL,
  `create_user` bigint DEFAULT NULL,
  `modify_time` datetime DEFAULT NULL,
  `modify_user` bigint DEFAULT NULL,
  `delete_status` tinyint(1) NOT NULL DEFAULT 0,
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_logistics_bill_batch_no` (`batch_no`),
  UNIQUE KEY `uk_logistics_bill_file` (`carrier_code`,`source_type`,`file_sha256`),
  KEY `idx_logistics_bill_batch_time` (`create_time`),
  KEY `idx_logistics_bill_batch_status` (`status`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

CREATE TABLE IF NOT EXISTS `logistics_bill_item` (
  `id` bigint NOT NULL,
  `batch_id` bigint DEFAULT NULL,
  `carrier_code` varchar(32) NOT NULL,
  `source_type` varchar(32) NOT NULL,
  `source_reference` varchar(128) DEFAULT NULL,
  `source_fingerprint` char(64) NOT NULL,
  `source_row_no` int DEFAULT NULL,
  `waybill_no` varchar(64) NOT NULL,
  `transaction_time` datetime DEFAULT NULL,
  `transaction_type` varchar(32) DEFAULT NULL,
  `payment_method` varchar(32) DEFAULT NULL,
  `total_amount` decimal(12,2) DEFAULT NULL,
  `principal_amount` decimal(12,2) DEFAULT NULL,
  `gift_amount` decimal(12,2) DEFAULT NULL,
  `card_suffix` varchar(8) DEFAULT NULL,
  `product_type` varchar(64) DEFAULT NULL,
  `billed_weight` decimal(10,3) DEFAULT NULL,
  `rental_order_id` bigint DEFAULT NULL,
  `rental_order_no` varchar(64) DEFAULT NULL,
  `match_type` varchar(16) DEFAULT NULL,
  `status` varchar(32) NOT NULL,
  `reason_code` varchar(64) DEFAULT NULL,
  `reason_message` varchar(255) DEFAULT NULL,
  `before_send_cost` decimal(12,2) DEFAULT NULL,
  `before_order_profit` decimal(12,2) DEFAULT NULL,
  `after_send_cost` decimal(12,2) DEFAULT NULL,
  `after_order_profit` decimal(12,2) DEFAULT NULL,
  `source_payload_json` json DEFAULT NULL,
  `applied_at` datetime DEFAULT NULL,
  `rolled_back_at` datetime DEFAULT NULL,
  `create_time` datetime DEFAULT NULL,
  `create_user` bigint DEFAULT NULL,
  `modify_time` datetime DEFAULT NULL,
  `modify_user` bigint DEFAULT NULL,
  `delete_status` tinyint(1) NOT NULL DEFAULT 0,
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_logistics_bill_batch_row` (`batch_id`,`source_row_no`),
  KEY `idx_logistics_bill_fingerprint` (`source_fingerprint`),
  KEY `idx_logistics_bill_waybill` (`waybill_no`),
  KEY `idx_logistics_bill_order` (`rental_order_id`),
  KEY `idx_logistics_bill_status_time` (`status`,`transaction_time`),
  CONSTRAINT `fk_logistics_bill_batch` FOREIGN KEY (`batch_id`) REFERENCES `logistics_bill_batch` (`id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

DROP PROCEDURE IF EXISTS `sp_logistics_bill_add_column`;
DELIMITER $$
CREATE PROCEDURE `sp_logistics_bill_add_column`(IN p_column varchar(64), IN p_definition text)
BEGIN
  IF NOT EXISTS (
    SELECT 1 FROM information_schema.columns
    WHERE table_schema=DATABASE() AND table_name='sf_fee_sync_change' AND column_name=p_column
  ) THEN
    SET @ddl = CONCAT('ALTER TABLE `sf_fee_sync_change` ADD COLUMN `', p_column, '` ', p_definition);
    PREPARE stmt FROM @ddl;
    EXECUTE stmt;
    DEALLOCATE PREPARE stmt;
  END IF;
END$$
DELIMITER ;

CALL `sp_logistics_bill_add_column`('source_type', "varchar(32) NOT NULL DEFAULT 'API_QUERY' AFTER `fee_query_id`");
CALL `sp_logistics_bill_add_column`('source_record_id', 'bigint DEFAULT NULL AFTER `source_type`');
CALL `sp_logistics_bill_add_column`('bill_item_id', 'bigint DEFAULT NULL AFTER `source_record_id`');
DROP PROCEDURE IF EXISTS `sp_logistics_bill_add_column`;

ALTER TABLE `sf_fee_sync_change` MODIFY COLUMN `fee_query_id` bigint DEFAULT NULL;

SET NAMES utf8mb4;
SET @expected_delivery_date_column_count := (
    SELECT COUNT(*)
    FROM information_schema.COLUMNS
    WHERE TABLE_SCHEMA = DATABASE()
      AND TABLE_NAME = 'equipment_direct_ship_plan'
      AND COLUMN_NAME = 'expected_delivery_date'
);
SET @expected_delivery_date_ddl := IF(
    @expected_delivery_date_column_count = 0,
    'ALTER TABLE equipment_direct_ship_plan ADD COLUMN expected_delivery_date DATE DEFAULT NULL AFTER min_transport_days',
    'SELECT ''equipment_direct_ship_plan.expected_delivery_date already exists'' AS message'
);
PREPARE expected_delivery_date_stmt FROM @expected_delivery_date_ddl;
EXECUTE expected_delivery_date_stmt;
DEALLOCATE PREPARE expected_delivery_date_stmt;

SET NAMES utf8mb4;
SET @actual_ship_date_column_count := (
    SELECT COUNT(*)
    FROM information_schema.COLUMNS
    WHERE TABLE_SCHEMA = DATABASE()
      AND TABLE_NAME = 'equipment_direct_ship_plan'
      AND COLUMN_NAME = 'actual_ship_date'
);
SET @actual_ship_date_ddl := IF(
    @actual_ship_date_column_count = 0,
    'ALTER TABLE equipment_direct_ship_plan ADD COLUMN actual_ship_date DATE DEFAULT NULL AFTER min_transport_days',
    'SELECT ''equipment_direct_ship_plan.actual_ship_date already exists'' AS message'
);
PREPARE actual_ship_date_stmt FROM @actual_ship_date_ddl;
EXECUTE actual_ship_date_stmt;
DEALLOCATE PREPARE actual_ship_date_stmt;

SET NAMES utf8mb4;
SET @deposit_platform_fixed_fee_ddl = IF(
  EXISTS (
    SELECT 1 FROM information_schema.COLUMNS
    WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'deposit_platform' AND COLUMN_NAME = 'fixed_fee'
  ),
  'SELECT 1',
  'ALTER TABLE `deposit_platform` ADD COLUMN `fixed_fee` DECIMAL(12,3) NOT NULL DEFAULT 0.000 COMMENT ''每张新订单固定免押费用（元）'' AFTER `fee_rate`'
);
PREPARE deposit_platform_fixed_fee_stmt FROM @deposit_platform_fixed_fee_ddl;
EXECUTE deposit_platform_fixed_fee_stmt;
DEALLOCATE PREPARE deposit_platform_fixed_fee_stmt;

SET @rental_order_deposit_fixed_fee_ddl = IF(
  EXISTS (
    SELECT 1 FROM information_schema.COLUMNS
    WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'rental_order' AND COLUMN_NAME = 'deposit_fixed_fee'
  ),
  'SELECT 1',
  'ALTER TABLE `rental_order` ADD COLUMN `deposit_fixed_fee` DECIMAL(12,3) NOT NULL DEFAULT 0.000 COMMENT ''每张订单固定免押费用快照（元）'' AFTER `deposit_fee_rate`'
);
PREPARE rental_order_deposit_fixed_fee_stmt FROM @rental_order_deposit_fixed_fee_ddl;
EXECUTE rental_order_deposit_fixed_fee_stmt;
DEALLOCATE PREPARE rental_order_deposit_fixed_fee_stmt;

SET NAMES utf8mb4;
CREATE TABLE IF NOT EXISTS `storage_card_product` (
  `id` bigint NOT NULL,
  `product_name` varchar(200) NOT NULL COMMENT '商品名称，如闪迪存储卡',
  `specification` varchar(100) NOT NULL COMMENT '规格容量，如128GB',
  `suggested_price` decimal(14,3) DEFAULT '0.000' COMMENT '建议销售单价',
  `default_cost` decimal(14,3) DEFAULT NULL COMMENT '参考成本单价(仅管理员可见)',
  `sort` int NOT NULL DEFAULT 0 COMMENT '排序',
  `status` tinyint(1) NOT NULL DEFAULT 1 COMMENT '1启用 0停用',
  `remark` varchar(500) DEFAULT NULL,
  `create_time` datetime NOT NULL DEFAULT CURRENT_TIMESTAMP,
  `create_user` bigint DEFAULT NULL,
  `modify_time` datetime NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
  `modify_user` bigint DEFAULT NULL,
  `delete_status` tinyint(1) NOT NULL DEFAULT 0,
  PRIMARY KEY (`id`),
  KEY `idx_sc_product_status` (`delete_status`, `status`, `sort`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='存储卡预设商品规格库';

SET NAMES utf8mb4;
CREATE TABLE IF NOT EXISTS storage_card_seller_mapping (
 account_id BIGINT NOT NULL, item_id VARCHAR(64) NOT NULL, sold_spec VARCHAR(180) NOT NULL,
 product_id BIGINT NOT NULL, PRIMARY KEY(account_id,item_id,sold_spec)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_bin;
CREATE TABLE IF NOT EXISTS storage_card_sync_review (
 account_id BIGINT NOT NULL, external_no VARCHAR(80) NOT NULL, reason VARCHAR(48) NOT NULL,
 first_seen DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP, PRIMARY KEY(account_id,external_no,reason)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;
CREATE TABLE IF NOT EXISTS storage_card_sync_release (
 singleton TINYINT PRIMARY KEY, cutover_local DATETIME NOT NULL, enabled TINYINT NOT NULL DEFAULT 0
) ENGINE=InnoDB;
CREATE TABLE IF NOT EXISTS storage_card_sync_receipt (
 account_id BIGINT NOT NULL, external_no VARCHAR(80) NOT NULL, ledger_id BIGINT NOT NULL,
 paid_at DATETIME NOT NULL, quantity INT NOT NULL, gross DECIMAL(18,3) NOT NULL,
 buyer_freight DECIMAL(18,3), capacity VARCHAR(180) NOT NULL, observations INT NOT NULL DEFAULT 1,
 PRIMARY KEY(account_id,external_no), UNIQUE KEY uk_card_sync_receipt_ledger(ledger_id)
) ENGINE=InnoDB;

SET NAMES utf8mb4;
CREATE TABLE IF NOT EXISTS payroll_month (
 id BIGINT NOT NULL PRIMARY KEY,
 create_time DATETIME,
 create_user BIGINT,
 modify_time DATETIME,
 modify_user BIGINT,
 delete_status TINYINT(1) NOT NULL DEFAULT 0,
 payroll_month CHAR(7) NOT NULL,
 status VARCHAR(255),
 revision BIGINT,
 total_amount DECIMAL(18,3),
 confirmed_at DATETIME,
 confirmed_by BIGINT,
 source_site VARCHAR(64) NOT NULL DEFAULT 'LOCAL',
 source_month_id BIGINT,
 source_revision BIGINT,
 source_hash CHAR(64),
 UNIQUE KEY uk_payroll_source_month(source_site,payroll_month),
 KEY idx_payroll_month_date(payroll_month,id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

CREATE TABLE IF NOT EXISTS payroll_employee (
 id BIGINT NOT NULL PRIMARY KEY,
 create_time DATETIME,
 create_user BIGINT,
 modify_time DATETIME,
 modify_user BIGINT,
 delete_status TINYINT(1) NOT NULL DEFAULT 0,
 month_id BIGINT,
 employee_key VARCHAR(255),
 user_id BIGINT,
 source_user_id BIGINT,
 username VARCHAR(255),
 user_name VARCHAR(255),
 amount DECIMAL(18,3),
 remark TEXT,
 UNIQUE KEY uk_payroll_employee(month_id,employee_key),
 KEY idx_payroll_month(month_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

CREATE TABLE IF NOT EXISTS payroll_allocation (
 id BIGINT NOT NULL PRIMARY KEY,
 create_time DATETIME,
 create_user BIGINT,
 modify_time DATETIME,
 modify_user BIGINT,
 delete_status TINYINT(1) NOT NULL DEFAULT 0,
 month_id BIGINT,
 revision BIGINT,
 equipment_id BIGINT,
 equipment_sn VARCHAR(255),
 equipment_name VARCHAR(255),
 category_id BIGINT,
 purchase_price DECIMAL(18,3),
 held_from DATE,
 held_to DATE,
 held_days INT,
 weight DECIMAL(24,3),
 amount DECIMAL(18,3),
 KEY idx_payroll_month(month_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

CREATE TABLE IF NOT EXISTS payroll_payment (
 id BIGINT NOT NULL PRIMARY KEY,
 create_time DATETIME,
 create_user BIGINT,
 modify_time DATETIME,
 modify_user BIGINT,
 delete_status TINYINT(1) NOT NULL DEFAULT 0,
 month_id BIGINT,
 employee_id BIGINT,
 payer_user_id BIGINT,
 payer_name VARCHAR(255),
 source_payer_user_id BIGINT,
 amount DECIMAL(18,3),
 payment_date DATE,
 proof_note TEXT,
 cash_flow_id BIGINT,
 request_id VARCHAR(128),
 payload_hash CHAR(64),
 UNIQUE KEY uk_payroll_request(request_id),
 UNIQUE KEY uk_payroll_cash_flow(cash_flow_id),
 KEY idx_payroll_month(month_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

CREATE TABLE IF NOT EXISTS payroll_audit (
 id BIGINT NOT NULL PRIMARY KEY,
 create_time DATETIME,
 create_user BIGINT,
 modify_time DATETIME,
 modify_user BIGINT,
 delete_status TINYINT(1) NOT NULL DEFAULT 0,
 month_id BIGINT,
 action VARCHAR(255),
 before_json LONGTEXT,
 after_json LONGTEXT,
 actor_id BIGINT,
 occurred_at DATETIME,
 KEY idx_payroll_month(month_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

SET NAMES utf8mb4;
CREATE TABLE IF NOT EXISTS payroll_order_confirmation (
 order_id BIGINT NOT NULL PRIMARY KEY,
 user_id BIGINT,
 confirmed_at DATETIME,
 evidence_kind VARCHAR(20) NOT NULL,
 evidence_ref VARCHAR(255),
 excluded BOOLEAN NOT NULL DEFAULT FALSE,
 reason VARCHAR(500),
 reviewed_by BIGINT,
 recorded_at DATETIME NOT NULL,
 KEY idx_payroll_confirmation_month (confirmed_at,user_id)
);
CREATE TABLE IF NOT EXISTS payroll_compensation (
 employee_id BIGINT NOT NULL PRIMARY KEY,
 base_amount DECIMAL(18,3) NOT NULL,
 per_order_amount DECIMAL(18,3) NOT NULL,
 order_count INT NOT NULL,
 commission_amount DECIMAL(18,3) NOT NULL,
 calculation_token VARCHAR(64) NOT NULL
);
CREATE TABLE IF NOT EXISTS payroll_commission_item (
 month_id BIGINT NOT NULL,
 revision BIGINT NOT NULL,
 user_id BIGINT NOT NULL,
 order_id BIGINT NOT NULL,
 order_no VARCHAR(80),
 equipment_name VARCHAR(255),
 confirmed_at DATETIME,
 order_status VARCHAR(30),
 per_order_amount DECIMAL(18,3) NOT NULL,
 amount DECIMAL(18,3) NOT NULL,
 included BOOLEAN NOT NULL,
 exclusion_reason VARCHAR(600),
 PRIMARY KEY(month_id,revision,user_id,order_id)
);

CREATE TABLE IF NOT EXISTS payroll_commission_revision (month_id BIGINT NOT NULL PRIMARY KEY,revision BIGINT NOT NULL);

-- 卖家账号 Cookie 会话状态 + 已有卖家快照精确关联补齐。
-- 仅新增状态字段；关联只处理 rental_order_id 为空且订单号完整字符串相等的快照。
SET NAMES utf8mb4;

DELIMITER $$
DROP PROCEDURE IF EXISTS ensure_xianyu_seller_session_status_20260904 $$
CREATE PROCEDURE ensure_xianyu_seller_session_status_20260904()
BEGIN
  IF NOT EXISTS (SELECT 1 FROM information_schema.columns
                 WHERE table_schema=DATABASE() AND table_name='xianyu_seller_account' AND column_name='session_status') THEN
    ALTER TABLE xianyu_seller_account ADD COLUMN session_status varchar(16) NOT NULL DEFAULT 'UNKNOWN' COMMENT 'UNKNOWN/VALID/EXPIRED/ERROR' AFTER session_identity_hash;
  END IF;
  IF NOT EXISTS (SELECT 1 FROM information_schema.columns
                 WHERE table_schema=DATABASE() AND table_name='xianyu_seller_account' AND column_name='session_checked_time') THEN
    ALTER TABLE xianyu_seller_account ADD COLUMN session_checked_time datetime DEFAULT NULL COMMENT '最近会话检查时间' AFTER session_status;
  END IF;
  IF NOT EXISTS (SELECT 1 FROM information_schema.columns
                 WHERE table_schema=DATABASE() AND table_name='xianyu_seller_account' AND column_name='session_error_code') THEN
    ALTER TABLE xianyu_seller_account ADD COLUMN session_error_code varchar(100) DEFAULT NULL COMMENT '脱敏会话错误分类' AFTER session_checked_time;
  END IF;
  IF NOT EXISTS (SELECT 1 FROM information_schema.statistics
                 WHERE table_schema=DATABASE() AND table_name='xianyu_seller_account' AND index_name='idx_xianyu_seller_account_session_alert') THEN
    ALTER TABLE xianyu_seller_account ADD KEY idx_xianyu_seller_account_session_alert(enabled, session_status, delete_status);
  END IF;
END $$
CALL ensure_xianyu_seller_session_status_20260904() $$
DROP PROCEDURE ensure_xianyu_seller_session_status_20260904 $$
DELIMITER ;

CREATE TABLE IF NOT EXISTS eq_rental_schedule (
  id BIGINT PRIMARY KEY, equipment_id BIGINT NOT NULL,
  start_date DATE NOT NULL, end_date DATE NOT NULL,
  type VARCHAR(32), status VARCHAR(32), customer_name VARCHAR(100),
  customer_mobile VARCHAR(32), price DECIMAL(12,2), deposit DECIMAL(12,2),
  remark TEXT, create_time DATETIME DEFAULT CURRENT_TIMESTAMP, create_user BIGINT,
  modify_time DATETIME DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
  modify_user BIGINT, delete_status TINYINT NOT NULL DEFAULT 0,
  INDEX schedule_range(equipment_id,start_date,end_date)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

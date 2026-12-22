-- AI 套壳网站 MySQL 8 数据库表结构（与设计文档 4.x 保持一致）
-- 使用方式：CREATE DATABASE aishell DEFAULT CHARACTER SET utf8mb4; 然后执行本脚本。

CREATE TABLE IF NOT EXISTS `user` (
  `id` BIGINT NOT NULL AUTO_INCREMENT,
  `username` VARCHAR(64) NOT NULL,
  `password_hash` VARCHAR(128) NOT NULL,
  `email` VARCHAR(128) DEFAULT NULL,
  `phone` VARCHAR(32) DEFAULT NULL,
  `status` TINYINT NOT NULL DEFAULT 1 COMMENT '1正常 0禁用',
  `created_at` DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
  `updated_at` DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_username` (`username`),
  UNIQUE KEY `uk_email` (`email`),
  UNIQUE KEY `uk_phone` (`phone`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

CREATE TABLE IF NOT EXISTS `verification_code` (
  `id` BIGINT NOT NULL AUTO_INCREMENT,
  `target` VARCHAR(128) NOT NULL COMMENT '手机号或邮箱',
  `target_type` VARCHAR(16) NOT NULL COMMENT 'PHONE / EMAIL',
  `code` VARCHAR(16) NOT NULL,
  `scene` VARCHAR(32) NOT NULL COMMENT 'REGISTER / LOGIN / RESET',
  `expires_at` DATETIME NOT NULL,
  `used` TINYINT NOT NULL DEFAULT 0,
  `created_at` DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
  PRIMARY KEY (`id`),
  KEY `idx_target_scene` (`target`, `target_type`, `scene`),
  KEY `idx_expires` (`expires_at`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

CREATE TABLE IF NOT EXISTS `user_account` (
  `user_id` BIGINT NOT NULL,
  `balance` DECIMAL(12,4) NOT NULL DEFAULT 0.0000 COMMENT '余额/点数',
  `version` INT NOT NULL DEFAULT 0 COMMENT '乐观锁版本',
  `updated_at` DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
  PRIMARY KEY (`user_id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

CREATE TABLE IF NOT EXISTS `recharge_order` (
  `id` BIGINT NOT NULL AUTO_INCREMENT,
  `order_no` VARCHAR(64) NOT NULL COMMENT '本地商户订单号',
  `external_order_no` VARCHAR(128) DEFAULT NULL COMMENT '外部充值接口订单号',
  `external_trade_no` VARCHAR(128) DEFAULT NULL COMMENT '外部支付交易号',
  `user_id` BIGINT NOT NULL,
  `amount` DECIMAL(12,2) NOT NULL COMMENT '充值金额',
  `channel` VARCHAR(32) DEFAULT NULL COMMENT '外部透传渠道标识',
  `pay_url` VARCHAR(1024) DEFAULT NULL COMMENT '支付链接/二维码内容',
  `status` TINYINT NOT NULL DEFAULT 0 COMMENT '0待支付 1成功 2失败 3关闭',
  `sync_status` TINYINT NOT NULL DEFAULT 0 COMMENT '0未同步 1已同步 2同步异常',
  `paid_at` DATETIME DEFAULT NULL,
  `last_sync_at` DATETIME DEFAULT NULL,
  `created_at` DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
  `updated_at` DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_order_no` (`order_no`),
  KEY `idx_user_status` (`user_id`, `status`),
  KEY `idx_status_sync` (`status`, `sync_status`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

CREATE TABLE IF NOT EXISTS `recharge_notify_log` (
  `id` BIGINT NOT NULL AUTO_INCREMENT,
  `order_no` VARCHAR(64) DEFAULT NULL,
  `raw_body` TEXT NOT NULL COMMENT '原始回调报文',
  `verify_result` TINYINT NOT NULL DEFAULT 0 COMMENT '0失败 1成功',
  `process_result` VARCHAR(32) DEFAULT NULL COMMENT 'SUCCESS / DUPLICATE / AMOUNT_MISMATCH / FAIL',
  `error_message` VARCHAR(512) DEFAULT NULL,
  `created_at` DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
  PRIMARY KEY (`id`),
  KEY `idx_order_no` (`order_no`),
  KEY `idx_created` (`created_at`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

CREATE TABLE IF NOT EXISTS `balance_ledger` (
  `id` BIGINT NOT NULL AUTO_INCREMENT,
  `user_id` BIGINT NOT NULL,
  `order_no` VARCHAR(64) DEFAULT NULL COMMENT '关联充值订单号或任务号',
  `change_amount` DECIMAL(12,4) NOT NULL COMMENT '正为充值/退款，负为消耗',
  `balance_after` DECIMAL(12,4) NOT NULL COMMENT '变动后余额',
  `biz_type` VARCHAR(32) NOT NULL COMMENT 'RECHARGE / CONSUME / REFUND / ADJUST',
  `remark` VARCHAR(256) DEFAULT NULL,
  `created_at` DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
  PRIMARY KEY (`id`),
  KEY `idx_user_created` (`user_id`, `created_at`),
  KEY `idx_order_no` (`order_no`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

CREATE TABLE IF NOT EXISTS `prompt_draft` (
  `id` BIGINT NOT NULL AUTO_INCREMENT,
  `user_id` BIGINT NOT NULL,
  `origin_text` TEXT NOT NULL COMMENT '用户原始输入',
  `optimized_text` TEXT NOT NULL COMMENT 'AI优化后文本',
  `task_type` VARCHAR(16) NOT NULL COMMENT 'IMAGE / VIDEO / COMIC',
  `model_id` VARCHAR(128) DEFAULT NULL COMMENT '用户选择的模型',
  `duration` INT DEFAULT NULL COMMENT '视频/漫剧时长',
  `status` VARCHAR(16) NOT NULL DEFAULT 'DRAFT' COMMENT 'DRAFT / CONFIRMED / SUPERSEDED',
  `created_at` DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
  `updated_at` DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
  PRIMARY KEY (`id`),
  KEY `idx_user_status` (`user_id`, `status`),
  KEY `idx_created` (`created_at`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

CREATE TABLE IF NOT EXISTS `ai_task` (
  `id` BIGINT NOT NULL AUTO_INCREMENT,
  `user_id` BIGINT NOT NULL,
  `task_type` VARCHAR(16) NOT NULL COMMENT 'IMAGE / VIDEO / COMIC',
  `model_id` VARCHAR(128) NOT NULL COMMENT '方舟模型ID',
  `model_version` VARCHAR(64) DEFAULT NULL COMMENT '前端选择的版本标识',
  `draft_id` BIGINT DEFAULT NULL COMMENT '确认的提示词草稿ID',
  `prompt` TEXT NOT NULL COMMENT '最终生成提示词',
  `duration` INT DEFAULT NULL COMMENT '视频/漫剧时长秒',
  `cost_amount` DECIMAL(12,4) NOT NULL DEFAULT 0 COMMENT '预扣费用',
  `provider_task_id` VARCHAR(128) DEFAULT NULL COMMENT '方舟侧任务ID',
  `status` VARCHAR(16) NOT NULL DEFAULT 'QUEUED'
    COMMENT 'QUEUED / RUNNING / SUCCEEDED / FAILED / CANCELED',
  `error_message` VARCHAR(512) DEFAULT NULL,
  `extra_json` JSON DEFAULT NULL COMMENT '漫剧分镜配置等扩展信息',
  `created_at` DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
  `started_at` DATETIME DEFAULT NULL,
  `finished_at` DATETIME DEFAULT NULL,
  PRIMARY KEY (`id`),
  KEY `idx_user_created` (`user_id`, `created_at`),
  KEY `idx_provider_task` (`provider_task_id`),
  KEY `idx_status` (`status`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

CREATE TABLE IF NOT EXISTS `generation_record` (
  `id` BIGINT NOT NULL AUTO_INCREMENT,
  `task_id` BIGINT NOT NULL,
  `user_id` BIGINT NOT NULL,
  `segment_no` INT NOT NULL DEFAULT 1 COMMENT '漫剧分镜序号，非漫剧为1',
  `media_type` VARCHAR(16) NOT NULL COMMENT 'IMAGE / VIDEO',
  `object_key` VARCHAR(512) NOT NULL COMMENT '对象存储键',
  `url` VARCHAR(1024) NOT NULL COMMENT '永久可访问URL',
  `thumbnail_url` VARCHAR(1024) DEFAULT NULL,
  `duration` INT DEFAULT NULL COMMENT '视频片段时长',
  `width` INT DEFAULT NULL,
  `height` INT DEFAULT NULL,
  `status` VARCHAR(16) NOT NULL DEFAULT 'ACTIVE' COMMENT 'ACTIVE / DELETED',
  `created_at` DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
  PRIMARY KEY (`id`),
  KEY `idx_task` (`task_id`),
  KEY `idx_user_created` (`user_id`, `created_at`),
  KEY `idx_task_segment` (`task_id`, `segment_no`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

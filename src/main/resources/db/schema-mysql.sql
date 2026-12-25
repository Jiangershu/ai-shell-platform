-- AI 套壳网站 MySQL 8 数据库表结构（与设计文档 4.x 保持一致）
-- 使用方式：CREATE DATABASE aishell DEFAULT CHARACTER SET utf8mb4; 然后执行本脚本。
-- 说明：所有表与字段均带 COMMENT，表结构变更时请同步维护注释。

CREATE TABLE IF NOT EXISTS `user` (
  `id` BIGINT NOT NULL AUTO_INCREMENT COMMENT '用户ID，主键',
  `username` VARCHAR(64) NOT NULL COMMENT '用户名，登录账号，全局唯一',
  `password_hash` VARCHAR(128) NOT NULL COMMENT '登录密码哈希（BCrypt）',
  `email` VARCHAR(128) DEFAULT NULL COMMENT '邮箱，可作为登录账号，全局唯一',
  `phone` VARCHAR(32) DEFAULT NULL COMMENT '手机号，可作为登录账号，全局唯一',
  `status` TINYINT NOT NULL DEFAULT 1 COMMENT '1正常 0禁用',
  `created_at` DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
  `updated_at` DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '最后更新时间',
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_username` (`username`),
  UNIQUE KEY `uk_email` (`email`),
  UNIQUE KEY `uk_phone` (`phone`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='用户账号表：保存用户名/邮箱/手机号登录所需的账号信息';

CREATE TABLE IF NOT EXISTS `verification_code` (
  `id` BIGINT NOT NULL AUTO_INCREMENT COMMENT '验证码记录ID，主键',
  `target` VARCHAR(128) NOT NULL COMMENT '手机号或邮箱',
  `target_type` VARCHAR(16) NOT NULL COMMENT 'PHONE / EMAIL',
  `code` VARCHAR(16) NOT NULL COMMENT '验证码内容',
  `scene` VARCHAR(32) NOT NULL COMMENT 'REGISTER / LOGIN / RESET',
  `expires_at` DATETIME NOT NULL COMMENT '验证码过期时间',
  `used` TINYINT NOT NULL DEFAULT 0 COMMENT '是否已使用：0未使用 1已使用',
  `created_at` DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '发送时间',
  PRIMARY KEY (`id`),
  KEY `idx_target_scene` (`target`, `target_type`, `scene`),
  KEY `idx_expires` (`expires_at`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='验证码表：记录注册/登录/重置密码场景下发的一次性验证码';

CREATE TABLE IF NOT EXISTS `user_account` (
  `user_id` BIGINT NOT NULL COMMENT '用户ID，与 user.id 一对一',
  `balance` DECIMAL(12,4) NOT NULL DEFAULT 0.0000 COMMENT '积分余额（1元=100积分，对齐字节跳动Seedance购买比例）',
  `version` INT NOT NULL DEFAULT 0 COMMENT '乐观锁版本',
  `updated_at` DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '积分最后更新时间',
  PRIMARY KEY (`user_id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='用户积分账户表：保存用户当前可用积分及乐观锁版本';

CREATE TABLE IF NOT EXISTS `recharge_order` (
  `id` BIGINT NOT NULL AUTO_INCREMENT COMMENT '充值订单ID，主键',
  `order_no` VARCHAR(64) NOT NULL COMMENT '本地商户订单号',
  `external_order_no` VARCHAR(128) DEFAULT NULL COMMENT '外部充值接口订单号',
  `external_trade_no` VARCHAR(128) DEFAULT NULL COMMENT '外部支付交易号',
  `user_id` BIGINT NOT NULL COMMENT '下单用户ID',
  `amount` DECIMAL(12,2) NOT NULL COMMENT '充值金额（元，按1元=100积分到账）',
  `channel` VARCHAR(32) DEFAULT NULL COMMENT '外部透传渠道标识',
  `pay_url` VARCHAR(1024) DEFAULT NULL COMMENT '支付链接/二维码内容',
  `status` TINYINT NOT NULL DEFAULT 0 COMMENT '0待支付 1成功 2失败 3关闭',
  `sync_status` TINYINT NOT NULL DEFAULT 0 COMMENT '0未同步 1已同步 2同步异常',
  `paid_at` DATETIME DEFAULT NULL COMMENT '支付成功时间',
  `last_sync_at` DATETIME DEFAULT NULL COMMENT '最后一次主动同步外部订单状态的时间',
  `created_at` DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '下单时间',
  `updated_at` DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '最后更新时间',
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_order_no` (`order_no`),
  KEY `idx_user_status` (`user_id`, `status`),
  KEY `idx_status_sync` (`status`, `sync_status`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='充值订单表：记录本地发起的外部充值订单及其支付状态';

CREATE TABLE IF NOT EXISTS `recharge_notify_log` (
  `id` BIGINT NOT NULL AUTO_INCREMENT COMMENT '回调日志ID，主键',
  `order_no` VARCHAR(64) DEFAULT NULL COMMENT '商户订单号，报文解析失败时为空',
  `raw_body` TEXT NOT NULL COMMENT '原始回调报文',
  `verify_result` TINYINT NOT NULL DEFAULT 0 COMMENT '0失败 1成功',
  `process_result` VARCHAR(32) DEFAULT NULL COMMENT 'SUCCESS / DUPLICATE / AMOUNT_MISMATCH / FAIL',
  `error_message` VARCHAR(512) DEFAULT NULL COMMENT '验签或处理失败时的错误信息',
  `created_at` DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '回调接收时间',
  PRIMARY KEY (`id`),
  KEY `idx_order_no` (`order_no`),
  KEY `idx_created` (`created_at`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='充值回调日志表：留存外部支付回调原文与验签/处理结果，便于对账排查';

CREATE TABLE IF NOT EXISTS `balance_ledger` (
  `id` BIGINT NOT NULL AUTO_INCREMENT COMMENT '流水ID，主键',
  `user_id` BIGINT NOT NULL COMMENT '所属用户ID',
  `order_no` VARCHAR(64) DEFAULT NULL COMMENT '关联充值订单号或任务号',
  `change_amount` DECIMAL(12,4) NOT NULL COMMENT '积分变动额：正为充值/退款，负为消耗',
  `balance_after` DECIMAL(12,4) NOT NULL COMMENT '变动后积分余额',
  `biz_type` VARCHAR(32) NOT NULL COMMENT 'RECHARGE / CONSUME / REFUND / ADJUST',
  `remark` VARCHAR(256) DEFAULT NULL COMMENT '流水备注说明',
  `created_at` DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '流水发生时间',
  PRIMARY KEY (`id`),
  KEY `idx_user_created` (`user_id`, `created_at`),
  KEY `idx_order_no` (`order_no`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='积分流水表：记录每一次充值、消耗、退款与人工调整，用于账单追溯';

CREATE TABLE IF NOT EXISTS `prompt_draft` (
  `id` BIGINT NOT NULL AUTO_INCREMENT COMMENT '草稿ID，主键',
  `user_id` BIGINT NOT NULL COMMENT '所属用户ID',
  `origin_text` TEXT NOT NULL COMMENT '用户原始输入',
  `optimized_text` TEXT NOT NULL COMMENT 'AI优化后文本',
  `task_type` VARCHAR(16) NOT NULL COMMENT 'IMAGE / VIDEO / COMIC',
  `model_id` VARCHAR(128) DEFAULT NULL COMMENT '用户选择的模型',
  `duration` INT DEFAULT NULL COMMENT '视频/漫剧时长（秒），图片任务为空',
  `aspect_ratio` VARCHAR(16) NOT NULL DEFAULT '16:9' COMMENT '画面尺寸比例：1:1 / 4:3 / 3:4 / 16:9 / 9:16 / 21:9',
  `status` VARCHAR(16) NOT NULL DEFAULT 'DRAFT' COMMENT 'DRAFT / CONFIRMED / SUPERSEDED',
  `created_at` DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
  `updated_at` DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '最后更新时间',
  PRIMARY KEY (`id`),
  KEY `idx_user_status` (`user_id`, `status`),
  KEY `idx_created` (`created_at`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='提示词草稿表：持久化“优化-确认-再优化”过程中的提示词文本与状态';

CREATE TABLE IF NOT EXISTS `ai_task` (
  `id` BIGINT NOT NULL AUTO_INCREMENT COMMENT '任务ID，主键',
  `user_id` BIGINT NOT NULL COMMENT '发起任务的用户ID',
  `task_type` VARCHAR(16) NOT NULL COMMENT 'IMAGE / VIDEO / COMIC',
  `model_id` VARCHAR(128) NOT NULL COMMENT '方舟模型ID',
  `model_version` VARCHAR(64) DEFAULT NULL COMMENT '前端选择的版本标识',
  `draft_id` BIGINT DEFAULT NULL COMMENT '确认的提示词草稿ID',
  `prompt` TEXT NOT NULL COMMENT '最终生成提示词',
  `duration` INT DEFAULT NULL COMMENT '视频/漫剧时长秒',
  `aspect_ratio` VARCHAR(16) NOT NULL DEFAULT '16:9' COMMENT '画面尺寸比例：1:1 / 4:3 / 3:4 / 16:9 / 9:16 / 21:9',
  `cost_amount` DECIMAL(12,4) NOT NULL DEFAULT 0 COMMENT '预扣积分',
  `provider_task_id` VARCHAR(128) DEFAULT NULL COMMENT '方舟侧任务ID',
  `status` VARCHAR(16) NOT NULL DEFAULT 'QUEUED' COMMENT 'QUEUED / RUNNING / SUCCEEDED / FAILED / CANCELED',
  `error_message` VARCHAR(512) DEFAULT NULL COMMENT '任务失败或取消的原因',
  `extra_json` LONGTEXT DEFAULT NULL COMMENT '漫剧分镜执行计划（含逐段时长、提示词与状态）等扩展信息',
  `deleted` TINYINT NOT NULL DEFAULT 0 COMMENT '是否已移入回收站：0否 1是（任务描述随产物一起进入回收站）',
  `created_at` DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '任务创建时间',
  `started_at` DATETIME DEFAULT NULL COMMENT '开始执行时间',
  `finished_at` DATETIME DEFAULT NULL COMMENT '结束时间（成功或失败均写入）',
  PRIMARY KEY (`id`),
  KEY `idx_user_created` (`user_id`, `created_at`),
  KEY `idx_provider_task` (`provider_task_id`),
  KEY `idx_status` (`status`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='AI 生成任务表：文字生成图片/视频/漫剧的任务主体与状态流转';

CREATE TABLE IF NOT EXISTS `generation_record` (
  `id` BIGINT NOT NULL AUTO_INCREMENT COMMENT '生成记录ID，主键',
  `task_id` BIGINT NOT NULL COMMENT '关联的任务ID（ai_task.id）',
  `user_id` BIGINT NOT NULL COMMENT '所属用户ID',
  `segment_no` INT NOT NULL DEFAULT 1 COMMENT '漫剧分镜序号，非漫剧为1',
  `media_type` VARCHAR(16) NOT NULL COMMENT 'IMAGE / VIDEO',
  `object_key` VARCHAR(512) NOT NULL COMMENT '对象存储键',
  `url` VARCHAR(1024) NOT NULL COMMENT '内部访问路径，下发接口时替换为带有效期的签名URL',
  `thumbnail_url` VARCHAR(1024) DEFAULT NULL COMMENT '缩略图URL，无缩略图时为空',
  `duration` INT DEFAULT NULL COMMENT '视频片段时长',
  `width` INT DEFAULT NULL COMMENT '画面宽度（像素）',
  `height` INT DEFAULT NULL COMMENT '画面高度（像素）',
  `status` VARCHAR(16) NOT NULL DEFAULT 'ACTIVE' COMMENT 'ACTIVE 正常 / DELETED 已移入回收站',
  `created_at` DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '生成记录创建时间',
  PRIMARY KEY (`id`),
  KEY `idx_task` (`task_id`),
  KEY `idx_user_created` (`user_id`, `created_at`),
  UNIQUE KEY `uk_task_segment` (`task_id`, `segment_no`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='生成结果记录表：保存任务产出的图片/视频/分镜文件地址与元数据';

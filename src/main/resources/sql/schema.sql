-- AiNexus AI Gateway final schema (MySQL 5.7 compatible)
--
-- Core design:
--   channel       : provider/channel-level connection and routing configuration
--   channel_model : models bound to a channel (one channel can bind many models)
--
-- Run this file for a NEW database. Existing databases created by the first version
-- must run sql/migration/V2__channel_model_binding.sql once instead.
CREATE DATABASE IF NOT EXISTS ainexus DEFAULT CHARACTER SET utf8mb4 COLLATE utf8mb4_general_ci;
USE ainexus;

CREATE TABLE IF NOT EXISTS `channel` (
    `id`                 BIGINT       NOT NULL AUTO_INCREMENT COMMENT 'Primary key',
    `name`               VARCHAR(128) NOT NULL COMMENT 'Human-readable channel name, e.g. BigModel-ZhiPu-Primary',
    `provider`           VARCHAR(64)  NOT NULL DEFAULT 'custom' COMMENT 'Provider code: zhipu/openai/deepseek/qwen/custom',
    `protocol`           VARCHAR(32)  NOT NULL DEFAULT 'openai-completions' COMMENT 'Primary production protocol: openai-completions/openai-responses/anthropic-messages',
    `supported_protocols` TEXT         NULL COMMENT 'JSON array of supported protocols; must include protocol',
    `protocol_config`    TEXT         NULL COMMENT 'JSON protocol override: requestPath/authHeader/authPrefix/headers',
    `base_url`           VARCHAR(512) NOT NULL COMMENT 'Provider Base URL',
    `api_key`            VARCHAR(512) NOT NULL COMMENT 'Provider API key, must be encrypted in production',
    `priority`           INT          NOT NULL DEFAULT 0 COMMENT 'Higher value wins; only same priority competes by weight',
    `weight`             INT          NOT NULL DEFAULT 1 COMMENT 'Weighted routing value within the same priority',
    `max_concurrent`     INT          NOT NULL DEFAULT 0 COMMENT 'Maximum in-flight requests; 0 means unlimited',
    `failure_count`      INT          NOT NULL DEFAULT 0 COMMENT 'Cumulative upstream failure count',
    `default_test_model` VARCHAR(128) NULL COMMENT 'Default public model used by management/test UI',
    `status`             TINYINT      NOT NULL DEFAULT 1 COMMENT '1=enabled, 0=disabled',
    `deleted`            TINYINT      NOT NULL DEFAULT 0 COMMENT 'Logical delete',
    `remark`             VARCHAR(512) NULL COMMENT 'Operator note',
    `create_time`        DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP,
    `update_time`        DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    PRIMARY KEY (`id`),
    UNIQUE KEY `uk_channel_name` (`name`),
    KEY `idx_channel_enabled_priority` (`status`, `deleted`, `priority`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='AI upstream channel configuration';

CREATE TABLE IF NOT EXISTS `gateway_token` (
    `id`                BIGINT       NOT NULL AUTO_INCREMENT COMMENT 'Primary key',
    `token`             VARCHAR(512) NOT NULL COMMENT 'Internal Bearer Token; encrypt at rest in production',
    `app_name`          VARCHAR(128) NOT NULL COMMENT 'Owning internal application',
    `rate_limit_config` TEXT         NULL COMMENT 'Optional JSON rate-limit configuration',
    `status`            TINYINT      NOT NULL DEFAULT 1 COMMENT '1=enabled, 0=disabled',
    `deleted`           TINYINT      NOT NULL DEFAULT 0 COMMENT 'Logical delete',
    `remark`            VARCHAR(512) NULL COMMENT 'Operator note',
    `create_time`       DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP,
    `update_time`       DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    PRIMARY KEY (`id`),
    UNIQUE KEY `uk_gateway_token` (`token`),
    KEY `idx_token_enabled` (`status`, `deleted`),
    KEY `idx_token_app` (`app_name`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='Internal application tokens';

CREATE TABLE IF NOT EXISTS `channel_model` (
    `id`                  BIGINT       NOT NULL AUTO_INCREMENT COMMENT 'Primary key',
    `channel_id`          BIGINT       NOT NULL COMMENT 'channel.id',
    `model_name`          VARCHAR(128) NOT NULL COMMENT 'Public model name accepted by gateway',
    `upstream_model_name` VARCHAR(128) NULL COMMENT 'Actual provider model name; null means same as model_name',
    `status`              TINYINT      NOT NULL DEFAULT 1 COMMENT '1=enabled, 0=disabled',
    `deleted`             TINYINT      NOT NULL DEFAULT 0 COMMENT 'Logical delete',
    `remark`              VARCHAR(512) NULL COMMENT 'Operator note',
    `create_time`         DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP,
    `update_time`         DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    PRIMARY KEY (`id`),
    UNIQUE KEY `uk_channel_model` (`channel_id`, `model_name`),
    KEY `idx_model_enabled` (`model_name`, `status`, `deleted`),
    KEY `idx_channel_enabled` (`channel_id`, `status`, `deleted`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='Models bound to upstream channels';

CREATE TABLE IF NOT EXISTS `request_audit_log` (
    `id`             BIGINT       NOT NULL AUTO_INCREMENT COMMENT 'Primary key',
    `request_id`     VARCHAR(64)  NULL COMMENT 'Gateway request correlation id',
    `app_name`          VARCHAR(128)  NULL COMMENT 'Authenticated internal application name',
    `api_key_name`      VARCHAR(128)  NULL COMMENT 'API key/app label snapshot',
    `account_id`        BIGINT        NULL COMMENT 'Console account snapshot',
    `user_name`         VARCHAR(128)  NULL COMMENT 'Console username snapshot',
    `request_model`     VARCHAR(128)  NULL COMMENT 'Requested public model',
    `upstream_model`    VARCHAR(128)  NULL COMMENT 'Actual upstream model snapshot',
    `target_channel`    VARCHAR(128)  NULL COMMENT 'Final attempted upstream channel',
    `provider`          VARCHAR(64)   NULL COMMENT 'Upstream provider snapshot',
    `upstream_account`  VARCHAR(128)  NULL COMMENT 'Selected upstream channel snapshot',
    `api_type`          VARCHAR(64)   NULL COMMENT 'Gateway API type',
    `stream`            TINYINT       NOT NULL DEFAULT 0 COMMENT '1=streaming request',
    `upstream_endpoint` VARCHAR(512)  NULL COMMENT 'Upstream base URL snapshot',
    `protocol_path`     VARCHAR(256)  NULL COMMENT 'Actual upstream request path snapshot',
    `model_group_names` VARCHAR(1000) NULL COMMENT 'Model group snapshot',
    `user_group_names`  VARCHAR(1000) NULL COMMENT 'User group snapshot',
    `prompt_tokens`     INT           NULL COMMENT 'Legacy estimated prompt tokens',
    `input_tokens`      BIGINT        NOT NULL DEFAULT 0 COMMENT 'Input tokens',
    `output_tokens`     BIGINT        NOT NULL DEFAULT 0 COMMENT 'Output tokens',
    `total_tokens`      BIGINT        NOT NULL DEFAULT 0 COMMENT 'Total tokens',
    `cache_tokens`      BIGINT        NOT NULL DEFAULT 0 COMMENT 'Cached input tokens',
    `status_code`       INT           NOT NULL COMMENT 'Gateway response HTTP status',
    `upstream_status_code` INT        NULL COMMENT 'Upstream HTTP status code',
    `latency_ms`     BIGINT       NOT NULL COMMENT 'End-to-end gateway latency in milliseconds',
    `first_token_ms` BIGINT       NULL COMMENT 'Time to first upstream response byte',
    `queue_ms`       BIGINT       NOT NULL DEFAULT 0 COMMENT 'Gateway queue time',
    `upstream_latency_ms` BIGINT  NULL COMMENT 'Upstream accumulated latency',
    `error_msg`      VARCHAR(1000) NULL COMMENT 'Truncated error summary; no request body or keys',
    `error_code`     VARCHAR(128)  NULL COMMENT 'Gateway or upstream error code',
    `create_time`    DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP,
    PRIMARY KEY (`id`),
    UNIQUE KEY `uk_audit_request_id` (`request_id`),
    KEY `idx_audit_request_id` (`request_id`),
    KEY `idx_audit_created` (`create_time`),
    KEY `idx_audit_account_created` (`account_id`, `create_time`),
    KEY `idx_audit_app_created` (`app_name`, `create_time`),
    KEY `idx_audit_channel_created` (`target_channel`, `create_time`),
    KEY `idx_audit_status_created` (`status_code`, `create_time`),
    KEY `idx_audit_user_created` (`user_name`, `create_time`),
    KEY `idx_audit_provider_created` (`provider`, `create_time`),
    KEY `idx_audit_api_created` (`api_type`, `create_time`),
    KEY `idx_audit_model_created` (`request_model`, `create_time`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='Asynchronous gateway request audit log';

CREATE TABLE IF NOT EXISTS `risk_audit_event` (
    `id` BIGINT NOT NULL AUTO_INCREMENT,
    `request_id` VARCHAR(64) NULL,
    `account_id` BIGINT NULL,
    `user_name` VARCHAR(128) NULL,
    `app_name` VARCHAR(128) NULL,
    `risk_category` VARCHAR(64) NOT NULL,
    `risk_score` INT NOT NULL,
    `matched_signals` VARCHAR(512) NOT NULL,
    `content_fingerprint` VARCHAR(64) NOT NULL,
    `content_preview` VARCHAR(280) NULL COMMENT 'Credential-redacted review excerpt; never full request body',
    `review_status` VARCHAR(32) NOT NULL DEFAULT 'PENDING',
    `create_time` DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
    PRIMARY KEY (`id`),
    KEY `idx_risk_created` (`create_time`),
    KEY `idx_risk_category_created` (`risk_category`, `create_time`),
    KEY `idx_risk_user_created` (`user_name`, `create_time`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='Manual acceptable-use review candidates; never enforcement decisions';

CREATE TABLE IF NOT EXISTS `mail_setting` (
    `id` BIGINT NOT NULL COMMENT 'Singleton row, always 1',
    `enabled` TINYINT NOT NULL DEFAULT 0,
    `host` VARCHAR(255) NULL,
    `port` INT NOT NULL DEFAULT 587,
    `username` VARCHAR(255) NULL,
    `password` VARCHAR(512) NULL COMMENT 'SMTP password or provider app password; server-side only',
    `from_address` VARCHAR(255) NULL,
    `from_name` VARCHAR(128) NULL,
    `start_tls_enabled` TINYINT NOT NULL DEFAULT 1,
    `ssl_enabled` TINYINT NOT NULL DEFAULT 0,
    `update_time` DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    PRIMARY KEY (`id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='SMTP mail delivery configuration';

CREATE TABLE IF NOT EXISTS `mail_log` (
    `id` BIGINT NOT NULL AUTO_INCREMENT COMMENT 'Primary key',
    `recipient` VARCHAR(254) NOT NULL COMMENT 'Recipient email address',
    `subject` VARCHAR(255) NOT NULL COMMENT 'Email subject line',
    `scenario` VARCHAR(32) NOT NULL DEFAULT 'TEST' COMMENT 'TEST or RELEASE_NOTE',
    `status` VARCHAR(16) NOT NULL COMMENT 'SUCCESS or FAILED',
    `error_message` VARCHAR(1000) NULL COMMENT 'Truncated failure reason, NULL on success',
    `release_note_id` BIGINT NULL COMMENT 'Related release note id',
    `create_time` DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
    PRIMARY KEY (`id`),
    KEY `idx_mail_log_scenario_created` (`scenario`, `create_time`),
    KEY `idx_mail_log_status_created` (`status`, `create_time`),
    KEY `idx_mail_log_recipient` (`recipient`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='Outbound mail delivery audit trail';

CREATE TABLE IF NOT EXISTS `release_note` (
    `id`           BIGINT         NOT NULL AUTO_INCREMENT COMMENT 'Primary key',
    `version`      VARCHAR(64)    NOT NULL COMMENT 'Release version',
    `title`        VARCHAR(160)   NOT NULL COMMENT 'Release title',
    `content`      VARCHAR(10000) NOT NULL COMMENT 'Release details in plain text',
    `status`       VARCHAR(16)    NOT NULL DEFAULT 'DRAFT' COMMENT 'DRAFT or PUBLISHED',
    `published_at` DATETIME       NULL COMMENT 'First publication time',
    `created_by`   VARCHAR(128)   NULL COMMENT 'Administrator username snapshot',
    `create_time`  DATETIME       NOT NULL DEFAULT CURRENT_TIMESTAMP,
    `update_time`  DATETIME       NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    PRIMARY KEY (`id`),
    KEY `idx_release_note_status_published` (`status`, `published_at`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='Console release notes';

CREATE TABLE IF NOT EXISTS `dynamic_form` (
    `id` BIGINT NOT NULL AUTO_INCREMENT,
    `title` VARCHAR(160) NOT NULL,
    `description` TEXT NOT NULL,
    `one_per_user` BOOLEAN NOT NULL,
    `fields` JSON NOT NULL,
    `status` ENUM('DRAFT', 'PUBLISHED', 'CLOSED') NOT NULL DEFAULT 'DRAFT',
    `published_version` INT NULL COMMENT 'Latest version; set in the same transaction as publishing',
    PRIMARY KEY (`id`),
    KEY `idx_dynamic_form_status_id` (`status`, `id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='Editable form drafts and publication state';

CREATE TABLE IF NOT EXISTS `dynamic_form_version` (
    `form_id` BIGINT NOT NULL,
    `version` INT NOT NULL,
    `title` VARCHAR(160) NOT NULL,
    `description` TEXT NOT NULL,
    `one_per_user` BOOLEAN NOT NULL,
    `fields` JSON NOT NULL,
    PRIMARY KEY (`form_id`, `version`),
    CONSTRAINT `fk_dynamic_form_version_form` FOREIGN KEY (`form_id`) REFERENCES `dynamic_form` (`id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='Immutable form snapshots';

CREATE TABLE IF NOT EXISTS `dynamic_form_submission` (
    `id` BIGINT NOT NULL AUTO_INCREMENT,
    `form_id` BIGINT NOT NULL,
    `version` INT NOT NULL,
    `account_id` BIGINT NOT NULL COMMENT 'Account identity snapshot; history survives account deletion',
    `username` VARCHAR(128) NOT NULL,
    `submitted_at` DATETIME(6) NOT NULL COMMENT 'UTC',
    `answers` JSON NOT NULL,
    PRIMARY KEY (`id`),
    KEY `idx_dynamic_submission_version` (`form_id`, `version`),
    KEY `idx_dynamic_submission_account` (`form_id`, `account_id`),
    KEY `idx_dynamic_submission_date` (`form_id`, `submitted_at`, `id`),
    CONSTRAINT `fk_dynamic_submission_version` FOREIGN KEY (`form_id`, `version`)
        REFERENCES `dynamic_form_version` (`form_id`, `version`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='Submitted answers and identity snapshots';

INSERT INTO `mail_setting` (`id`) VALUES (1)
ON DUPLICATE KEY UPDATE `id` = `id`;

-- Development bootstrap Token. Production should replace it using your secret-management process.
INSERT INTO `gateway_token` (`token`, `app_name`, `status`, `remark`)
SELECT 'sk-ainexus-dev-team-a', 'dev-team-a', 1, 'Bootstrap development token'
WHERE NOT EXISTS (SELECT 1 FROM `gateway_token` WHERE `token` = 'sk-ainexus-dev-team-a');

INSERT INTO `gateway_token` (`token`, `app_name`, `status`, `remark`)
SELECT 'sk-ainexus-dev-team-b', 'dev-team-b', 1, 'Bootstrap development token'
WHERE NOT EXISTS (SELECT 1 FROM `gateway_token` WHERE `token` = 'sk-ainexus-dev-team-b');

-- Example: one BigModel (ZhiPu) channel binds multiple public models.
-- Replace sk-xxxx before enabling it in production.
INSERT INTO `channel` (`name`, `provider`, `protocol`, `base_url`, `api_key`, `priority`, `weight`, `max_concurrent`, `default_test_model`, `status`, `remark`)
SELECT 'BigModel-ZhiPu', 'zhipu', 'openai-completions', 'https://open.bigmodel.cn/api/paas/v4', 'sk-xxxx', 100, 10, 50, 'GLM-5.3', 0,
       'Example only. Replace API key then set status=1.'
WHERE NOT EXISTS (SELECT 1 FROM `channel` WHERE `name` = 'BigModel-ZhiPu');

INSERT INTO `channel_model` (`channel_id`, `model_name`, `upstream_model_name`, `status`, `remark`)
SELECT c.id, model_binding.model_name, NULL, 1, 'BigModel-ZhiPu example binding'
FROM `channel` c
JOIN (
    SELECT 'GLM-5.3' AS model_name
    UNION ALL SELECT 'GLM-5.3-FLASH'
    UNION ALL SELECT 'GLM-5.2'
) model_binding
WHERE c.name = 'BigModel-ZhiPu'
  AND NOT EXISTS (
      SELECT 1 FROM `channel_model` cm
      WHERE cm.channel_id = c.id AND cm.model_name = model_binding.model_name
  );

-- Activity eligibility snapshots and draw results (V34).
CREATE TABLE IF NOT EXISTS activity (
 id BIGINT NOT NULL AUTO_INCREMENT PRIMARY KEY,
 title VARCHAR(128) NOT NULL, description TEXT NULL,
 scope VARCHAR(16) NOT NULL, start_time DATETIME NOT NULL, end_time DATETIME NOT NULL,
 draw_time DATETIME NOT NULL, winner_count INT NULL,
 snapshot_at DATETIME NULL, drawn_at DATETIME NULL,
 archived_at DATETIME NULL,
 create_time DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
 KEY idx_activity_due (drawn_at,end_time,draw_time)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;
CREATE TABLE IF NOT EXISTS activity_target (
 activity_id BIGINT NOT NULL, target_id BIGINT NOT NULL,
 PRIMARY KEY(activity_id,target_id),
 CONSTRAINT fk_activity_target FOREIGN KEY(activity_id) REFERENCES activity(id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;
CREATE TABLE IF NOT EXISTS activity_participant (
 activity_id BIGINT NOT NULL, account_id BIGINT NOT NULL, winner TINYINT NOT NULL DEFAULT 0,
 PRIMARY KEY(activity_id,account_id),
 CONSTRAINT fk_activity_participant FOREIGN KEY(activity_id) REFERENCES activity(id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

CREATE TABLE IF NOT EXISTS `console_login_setting` (
    `id` TINYINT NOT NULL PRIMARY KEY,
    `password_enabled` TINYINT NOT NULL DEFAULT 1,
    `github_enabled` TINYINT NOT NULL DEFAULT 0,
    `cas_enabled` TINYINT NOT NULL DEFAULT 0,
    `cas_server_url` VARCHAR(512) NOT NULL DEFAULT '',
    `public_base_url` VARCHAR(512) NOT NULL DEFAULT '',
    `legacy_bound_github_only` TINYINT NOT NULL DEFAULT 0 COMMENT 'Preserve V18 until the first explicit login settings save'
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;
INSERT IGNORE INTO `console_login_setting` (`id`) VALUES (1);

-- Operational example:
-- INSERT INTO channel (name, provider, protocol, protocol_config, base_url, api_key, priority, weight, max_concurrent, default_test_model)
-- VALUES ('BigModel-Primary', 'zhipu', 'openai', '{"requestPath":"/chat/completions"}',
--         'https://open.bigmodel.cn/api/paas/v4', 'sk-real-key', 100, 10, 50, 'GLM-5.3');
-- INSERT INTO channel_model (channel_id, model_name) VALUES
--   (LAST_INSERT_ID(), 'GLM-5.3'),
--   (LAST_INSERT_ID(), 'GLM-5.3-FLASH'),
--   (LAST_INSERT_ID(), 'GLM-5.2');

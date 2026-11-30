-- V32: outbound mail delivery audit trail (release-note notifications and SMTP tests).
USE ainexus;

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

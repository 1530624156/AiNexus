-- V33: versioned dynamic forms and submission history (MySQL 5.7+).
USE ainexus;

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

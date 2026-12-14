-- Run after V35. Do not overwrite choices when re-running the migration.
USE ainexus;

CREATE TABLE IF NOT EXISTS `console_login_setting` (
    `id` TINYINT NOT NULL PRIMARY KEY,
    `password_enabled` TINYINT NOT NULL DEFAULT 1,
    `github_enabled` TINYINT NOT NULL DEFAULT 0,
    `cas_enabled` TINYINT NOT NULL DEFAULT 0,
    `cas_server_url` VARCHAR(512) NOT NULL DEFAULT '',
    `public_base_url` VARCHAR(512) NOT NULL DEFAULT '',
    `legacy_bound_github_only` TINYINT NOT NULL DEFAULT 0 COMMENT 'Preserve V18 until the first explicit login settings save'
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

-- Before V36 GitHub sign-in was available whenever OAuth was configured.
INSERT IGNORE INTO `console_login_setting` (`id`, `github_enabled`, `legacy_bound_github_only`)
SELECT 1, EXISTS (
    SELECT 1 FROM `github_star_setting` WHERE `id` = 1
    AND TRIM(`oauth_client_id`) <> '' AND TRIM(`oauth_client_secret`) <> '' AND TRIM(`public_base_url`) <> ''
), `github_login_only` FROM `gateway_runtime_setting` WHERE `id` = 1;
INSERT IGNORE INTO `console_login_setting` (`id`) VALUES (1);

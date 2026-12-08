-- Activity eligibility snapshots and immutable draw results. Apply manually.
USE ainexus;
CREATE TABLE IF NOT EXISTS activity (
 id BIGINT NOT NULL AUTO_INCREMENT PRIMARY KEY,
 title VARCHAR(128) NOT NULL, description TEXT NULL,
 scope VARCHAR(16) NOT NULL, start_time DATETIME NOT NULL, end_time DATETIME NOT NULL,
 draw_time DATETIME NOT NULL, winner_count INT NULL,
 snapshot_at DATETIME NULL, drawn_at DATETIME NULL,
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

USE ainexus;

ALTER TABLE `request_audit_log`
    ADD KEY `idx_audit_account_created` (`account_id`, `create_time`);

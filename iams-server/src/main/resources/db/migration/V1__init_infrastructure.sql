-- M00 Initial Infrastructure Migration
-- Establishes append-only audit persistence without premature user or domain tables.

CREATE TABLE IF NOT EXISTS audit_log (
    event_id BIGINT NOT NULL AUTO_INCREMENT,
    occurred_at_utc DATETIME(6) NOT NULL,
    actor_type VARCHAR(50) NOT NULL,
    acting_user_id BIGINT NULL,
    institutional_person_id VARCHAR(64) NULL,
    event_category VARCHAR(32) NOT NULL,
    action_type VARCHAR(100) NOT NULL,
    target_entity_type VARCHAR(100) NOT NULL,
    target_entity_id VARCHAR(128) NULL,
    before_summary JSON NULL,
    after_summary JSON NULL,
    reason VARCHAR(500) NULL,
    request_id VARCHAR(64) NOT NULL,
    PRIMARY KEY (event_id),
    INDEX idx_audit_occurred_at (occurred_at_utc),
    INDEX idx_audit_category_action (event_category, action_type),
    INDEX idx_audit_target (target_entity_type, target_entity_id),
    INDEX idx_audit_actor (acting_user_id, institutional_person_id),
    INDEX idx_audit_request_id (request_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

CREATE TRIGGER trg_audit_log_prevent_update
BEFORE UPDATE ON audit_log
FOR EACH ROW
BEGIN
    SIGNAL SQLSTATE '45000'
        SET MESSAGE_TEXT = 'audit_log is append-only: UPDATE operations are prohibited';
END;

CREATE TRIGGER trg_audit_log_prevent_delete
BEFORE DELETE ON audit_log
FOR EACH ROW
BEGIN
    SIGNAL SQLSTATE '45000'
        SET MESSAGE_TEXT = 'audit_log is append-only: DELETE operations are prohibited';
END;

-- M07 Centralized In-App Notifications Migration
-- Strictly sequential after V1-V9 (Flyway outOfOrder = false).
-- Zero duplicate notification inbox tables in M06/M09/M10; all modules publish here via NotificationPublisher.

CREATE TABLE IF NOT EXISTS notification (
    notification_id     BIGINT       NOT NULL AUTO_INCREMENT,
    idempotency_key     VARCHAR(128) NOT NULL,
    recipient_user_id   BIGINT       NOT NULL,
    event_type          VARCHAR(64)  NOT NULL,
    entity_type         VARCHAR(64)  NOT NULL,
    entity_id           BIGINT       NULL,
    title               VARCHAR(200) NOT NULL,
    message             VARCHAR(600) NOT NULL,
    created_at_utc      DATETIME(6)  NOT NULL,
    acknowledged_at_utc DATETIME(6)  NULL,
    PRIMARY KEY (notification_id),
    UNIQUE KEY uk_notification_idemp_recipient (idempotency_key, recipient_user_id),
    INDEX idx_notification_recipient_unread (recipient_user_id, acknowledged_at_utc, created_at_utc DESC),
    INDEX idx_notification_entity (entity_type, entity_id),
    CONSTRAINT fk_notification_recipient
        FOREIGN KEY (recipient_user_id) REFERENCES user_account (user_id) ON DELETE RESTRICT
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

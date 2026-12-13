-- M02 Deferred Location Custodian Integration
-- Connects V2.location with V3.user_account without modifying V2 or V3.
-- Strictly precedes M04 V7 migration (flyway.outOfOrder=false).

ALTER TABLE location
    ADD COLUMN location_custodian_user_id BIGINT NULL AFTER description,
    ADD COLUMN location_custodian_updated_at_utc DATETIME(6) NULL AFTER location_custodian_user_id,
    ADD COLUMN location_custodian_updated_by_user_id BIGINT NULL AFTER location_custodian_updated_at_utc,
    ADD INDEX idx_location_custodian (location_custodian_user_id),
    ADD CONSTRAINT fk_location_custodian
        FOREIGN KEY (location_custodian_user_id) REFERENCES user_account (user_id) ON DELETE RESTRICT,
    ADD CONSTRAINT fk_location_custodian_updated_by
        FOREIGN KEY (location_custodian_updated_by_user_id) REFERENCES user_account (user_id) ON DELETE RESTRICT,
    ADD CONSTRAINT chk_location_custodian_type
        CHECK (location_custodian_user_id IS NULL OR location_type IN ('ROOM', 'STORAGE_AREA', 'OTHER'));

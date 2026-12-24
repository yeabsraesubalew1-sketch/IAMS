-- Auto-generated institutional asset tag sequence counter (per normalized type segment).
-- Strictly sequential after V1-V11 (Flyway outOfOrder = false).
-- Preserves individual_asset.asset_tag NOT NULL UNIQUE; only manual input becomes optional.

CREATE TABLE IF NOT EXISTS asset_tag_sequence (
    type_segment VARCHAR(16) NOT NULL,
    next_number  BIGINT      NOT NULL DEFAULT 1,
    PRIMARY KEY (type_segment),
    CONSTRAINT chk_asset_tag_seq_next CHECK (next_number >= 1)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

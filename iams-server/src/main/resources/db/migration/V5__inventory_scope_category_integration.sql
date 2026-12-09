-- M01 / M03 Asset Manager Category-Scope Integration
-- Completes M01's deferred Asset Manager category-scope association without duplicating category data
-- and without modifying V3 or consuming reserved slot V6.

CREATE TABLE IF NOT EXISTS asset_manager_scope_category (
    scope_id    BIGINT NOT NULL,
    category_id BIGINT NOT NULL,
    PRIMARY KEY (scope_id, category_id),
    INDEX idx_am_scope_cat_category (category_id),
    CONSTRAINT fk_am_scope_cat_scope
        FOREIGN KEY (scope_id) REFERENCES asset_manager_scope (scope_id) ON DELETE CASCADE,
    CONSTRAINT fk_am_scope_cat_category
        FOREIGN KEY (category_id) REFERENCES asset_category (category_id) ON DELETE RESTRICT
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

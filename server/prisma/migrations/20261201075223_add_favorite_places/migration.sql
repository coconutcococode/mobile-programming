-- CreateTable
CREATE TABLE `favorite_places` (
    `id` CHAR(36) COLLATE utf8mb4_0900_bin NOT NULL,
    `firebase_uid` VARCHAR(128) COLLATE utf8mb4_0900_bin NOT NULL,
    `source` ENUM('KAKAO') NOT NULL DEFAULT 'KAKAO',
    `place_id` VARCHAR(64) COLLATE utf8mb4_0900_bin NOT NULL,
    `alias` VARCHAR(20) NOT NULL,
    `lookup_type` ENUM('SEARCH', 'NEARBY') NOT NULL,
    `search_keyword` VARCHAR(100) NULL,
    `nearby_category` ENUM('CAFE', 'CONVENIENCE_STORE', 'RESTAURANT', 'CULTURE') NULL,
    `center_latitude` DECIMAL(6, 3) NULL,
    `center_longitude` DECIMAL(6, 3) NULL,
    `created_at` DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
    `updated_at` DATETIME(3) NOT NULL,

    INDEX `idx_favorite_places_account_updated`(`firebase_uid`, `updated_at` DESC),
    UNIQUE INDEX `uq_favorite_places_account_place`(`firebase_uid`, `source`, `place_id`),
    PRIMARY KEY (`id`),
    CONSTRAINT `chk_favorite_places_alias` CHECK (CHAR_LENGTH(TRIM(`alias`)) > 0),
    CONSTRAINT `chk_favorite_places_lookup` CHECK (
        (`lookup_type` = 'SEARCH'
            AND `search_keyword` IS NOT NULL
            AND CHAR_LENGTH(TRIM(`search_keyword`)) > 0
            AND `nearby_category` IS NULL
            AND `center_latitude` IS NULL
            AND `center_longitude` IS NULL)
        OR (`lookup_type` = 'NEARBY'
            AND `search_keyword` IS NULL
            AND `nearby_category` IS NOT NULL
            AND `center_latitude` IS NOT NULL
            AND `center_longitude` IS NOT NULL
            AND `center_latitude` BETWEEN -90 AND 90
            AND `center_longitude` BETWEEN -180 AND 180)
    )
) ENGINE=InnoDB DEFAULT CHARACTER SET utf8mb4 COLLATE utf8mb4_unicode_ci;

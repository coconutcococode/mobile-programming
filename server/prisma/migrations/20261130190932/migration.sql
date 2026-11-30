-- DropForeignKey
ALTER TABLE `subway_pattern_stops` DROP FOREIGN KEY `fk_subway_pattern_stops_pattern`;

-- DropIndex
DROP INDEX `uq_subway_pattern_stops_station` ON `subway_pattern_stops`;

-- CreateTable
CREATE TABLE `subway_timetable_rows` (
    `source_version` VARCHAR(128) NOT NULL,
    `source_row_id` INTEGER UNSIGNED NOT NULL,
    `line_number` TINYINT UNSIGNED NOT NULL,
    `station_code` VARCHAR(64) NOT NULL,
    `station_name` VARCHAR(128) NOT NULL,
    `day_code` VARCHAR(3) NOT NULL,
    `direction_code` VARCHAR(4) NOT NULL,
    `is_express` BOOLEAN NOT NULL,
    `train_code` VARCHAR(32) NOT NULL,
    `arrival_seconds` INTEGER UNSIGNED NULL,
    `departure_seconds` INTEGER UNSIGNED NULL,
    `origin_name` VARCHAR(128) NOT NULL,
    `destination_name` VARCHAR(128) NOT NULL,

    PRIMARY KEY (`source_version`, `source_row_id`)
) DEFAULT CHARACTER SET utf8mb4 COLLATE utf8mb4_unicode_ci;

-- CreateIndex
CREATE INDEX `idx_subway_pattern_stops_pattern_station` ON `subway_pattern_stops`(`line_id`, `pattern_id`, `station_id`);

-- AddForeignKey
ALTER TABLE `subway_pattern_stops` ADD CONSTRAINT `fk_subway_pattern_stops_pattern` FOREIGN KEY (`line_id`, `pattern_id`) REFERENCES `subway_patterns`(`line_id`, `pattern_id`) ON DELETE RESTRICT ON UPDATE RESTRICT;

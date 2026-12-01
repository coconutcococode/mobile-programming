-- CreateTable
CREATE TABLE `bus_routes` (
    `route_id` VARCHAR(64) NOT NULL,
    `route_number` VARCHAR(32) NOT NULL,
    `route_type` VARCHAR(32) NULL,

    INDEX `idx_bus_routes_number`(`route_number`),
    PRIMARY KEY (`route_id`)
) DEFAULT CHARACTER SET utf8mb4 COLLATE utf8mb4_unicode_ci;

-- CreateTable
CREATE TABLE `bus_stops` (
    `stop_id` VARCHAR(64) NOT NULL,
    `ars_id` VARCHAR(32) NULL,
    `name` VARCHAR(128) NOT NULL,
    `normalized_name` VARCHAR(128) NOT NULL,
    `latitude` DOUBLE NOT NULL,
    `longitude` DOUBLE NOT NULL,

    INDEX `idx_bus_stops_normalized_name`(`normalized_name`),
    PRIMARY KEY (`stop_id`)
) DEFAULT CHARACTER SET utf8mb4 COLLATE utf8mb4_unicode_ci;

-- CreateTable
CREATE TABLE `bus_route_stops` (
    `route_id` VARCHAR(64) NOT NULL,
    `stop_sequence` INTEGER UNSIGNED NOT NULL,
    `stop_id` VARCHAR(64) NOT NULL,
    `direction_code` VARCHAR(32) NULL,

    INDEX `idx_bus_route_stops_stop_route`(`stop_id`, `route_id`),
    PRIMARY KEY (`route_id`, `stop_sequence`)
) DEFAULT CHARACTER SET utf8mb4 COLLATE utf8mb4_unicode_ci;

-- CreateTable
CREATE TABLE `subway_stations` (
    `line_id` VARCHAR(32) NOT NULL,
    `station_id` VARCHAR(64) NOT NULL,
    `name` VARCHAR(128) NOT NULL,
    `normalized_name` VARCHAR(128) NOT NULL,
    `api_station_name` VARCHAR(128) NULL,
    `realtime_station_id` VARCHAR(64) NULL,
    `latitude` DOUBLE NULL,
    `longitude` DOUBLE NULL,

    INDEX `idx_subway_stations_name_line`(`normalized_name`, `line_id`),
    PRIMARY KEY (`line_id`, `station_id`)
) DEFAULT CHARACTER SET utf8mb4 COLLATE utf8mb4_unicode_ci;

-- CreateTable
CREATE TABLE `subway_patterns` (
    `line_id` VARCHAR(32) NOT NULL,
    `pattern_id` VARCHAR(96) NOT NULL,
    `direction` VARCHAR(8) NOT NULL,
    `service_kind` VARCHAR(8) NOT NULL,
    `headsign` VARCHAR(128) NULL,
    `terminal_station_id` VARCHAR(64) NULL,

    INDEX `idx_subway_patterns_terminal`(`line_id`, `terminal_station_id`),
    PRIMARY KEY (`line_id`, `pattern_id`)
) DEFAULT CHARACTER SET utf8mb4 COLLATE utf8mb4_unicode_ci;

-- CreateTable
CREATE TABLE `subway_pattern_stops` (
    `line_id` VARCHAR(32) NOT NULL,
    `pattern_id` VARCHAR(96) NOT NULL,
    `stop_sequence` INTEGER UNSIGNED NOT NULL,
    `station_id` VARCHAR(64) NOT NULL,

    INDEX `idx_subway_pattern_stops_station`(`line_id`, `station_id`),
    UNIQUE INDEX `uq_subway_pattern_stops_station`(`line_id`, `pattern_id`, `station_id`),
    PRIMARY KEY (`line_id`, `pattern_id`, `stop_sequence`)
) DEFAULT CHARACTER SET utf8mb4 COLLATE utf8mb4_unicode_ci;

-- CreateTable
CREATE TABLE `subway_departures` (
    `line_id` VARCHAR(32) NOT NULL,
    `pattern_id` VARCHAR(96) NOT NULL,
    `stop_sequence` INTEGER UNSIGNED NOT NULL,
    `day_type` VARCHAR(12) NOT NULL,
    `departure_seconds` INTEGER UNSIGNED NOT NULL,

    PRIMARY KEY (`line_id`, `pattern_id`, `stop_sequence`, `day_type`, `departure_seconds`)
) DEFAULT CHARACTER SET utf8mb4 COLLATE utf8mb4_unicode_ci;

-- CreateTable
CREATE TABLE `public_dataset_imports` (
    `dataset` VARCHAR(32) NOT NULL,
    `source_version` VARCHAR(128) NULL,
    `loaded_at` DATETIME(3) NOT NULL,
    `row_count` INTEGER UNSIGNED NOT NULL,

    PRIMARY KEY (`dataset`)
) DEFAULT CHARACTER SET utf8mb4 COLLATE utf8mb4_unicode_ci;

-- AddForeignKey
ALTER TABLE `bus_route_stops` ADD CONSTRAINT `fk_bus_route_stops_route` FOREIGN KEY (`route_id`) REFERENCES `bus_routes`(`route_id`) ON DELETE RESTRICT ON UPDATE RESTRICT;

-- AddForeignKey
ALTER TABLE `bus_route_stops` ADD CONSTRAINT `fk_bus_route_stops_stop` FOREIGN KEY (`stop_id`) REFERENCES `bus_stops`(`stop_id`) ON DELETE RESTRICT ON UPDATE RESTRICT;

-- AddForeignKey
ALTER TABLE `subway_patterns` ADD CONSTRAINT `fk_subway_patterns_terminal` FOREIGN KEY (`line_id`, `terminal_station_id`) REFERENCES `subway_stations`(`line_id`, `station_id`) ON DELETE RESTRICT ON UPDATE RESTRICT;

-- AddForeignKey
ALTER TABLE `subway_pattern_stops` ADD CONSTRAINT `fk_subway_pattern_stops_pattern` FOREIGN KEY (`line_id`, `pattern_id`) REFERENCES `subway_patterns`(`line_id`, `pattern_id`) ON DELETE RESTRICT ON UPDATE RESTRICT;

-- AddForeignKey
ALTER TABLE `subway_pattern_stops` ADD CONSTRAINT `fk_subway_pattern_stops_station` FOREIGN KEY (`line_id`, `station_id`) REFERENCES `subway_stations`(`line_id`, `station_id`) ON DELETE RESTRICT ON UPDATE RESTRICT;

-- AddForeignKey
ALTER TABLE `subway_departures` ADD CONSTRAINT `fk_subway_departures_pattern_stop` FOREIGN KEY (`line_id`, `pattern_id`, `stop_sequence`) REFERENCES `subway_pattern_stops`(`line_id`, `pattern_id`, `stop_sequence`) ON DELETE RESTRICT ON UPDATE RESTRICT;

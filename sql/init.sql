CREATE DATABASE IF NOT EXISTS `badminton_booking`
  DEFAULT CHARACTER SET utf8mb4
  DEFAULT COLLATE utf8mb4_unicode_ci;

USE `badminton_booking`;

-- 场馆表（支持 GEO 附近场馆距离排序）
CREATE TABLE IF NOT EXISTS `tb_venue` (
    `id`           BIGINT         NOT NULL AUTO_INCREMENT COMMENT '场馆ID',
    `name`         VARCHAR(100)   NOT NULL COMMENT '场馆名称',
    `city`         VARCHAR(50)    NOT NULL COMMENT '城市',
    `address`      VARCHAR(255)   NOT NULL COMMENT '详细地址',
    `longitude`    DECIMAL(10, 6) NOT NULL COMMENT '经度',
    `latitude`     DECIMAL(10, 6) NOT NULL COMMENT '纬度',
    `open_hours`   VARCHAR(50)    NOT NULL DEFAULT '08:00-22:00' COMMENT '营业时间',
    `price_per_hr` DECIMAL(10, 2) NOT NULL COMMENT '参考单价(元/小时)',
    `phone`        VARCHAR(32)    DEFAULT NULL COMMENT '联系电话',
    `status`       TINYINT        NOT NULL DEFAULT 1 COMMENT '1营业 0休息',
    `created_at`   DATETIME       NOT NULL DEFAULT CURRENT_TIMESTAMP,
    `updated_at`   DATETIME       NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    PRIMARY KEY (`id`),
    KEY `idx_city_status` (`city`, `status`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='羽毛球场馆表';

-- 场地时段库存表（支持单小时/连续2小时抢场与对账）
CREATE TABLE IF NOT EXISTS `tb_court_slot` (
    `id`           BIGINT         NOT NULL AUTO_INCREMENT COMMENT '时段ID',
    `venue_id`     BIGINT         NOT NULL COMMENT '场馆ID',
    `court_no`     INT            NOT NULL COMMENT '场地编号',
    `slot_date`    DATE           NOT NULL COMMENT '预约日期',
    `start_hour`   TINYINT        NOT NULL COMMENT '开始小时(0-23)',
    `end_hour`     TINYINT        NOT NULL COMMENT '结束小时(1-24)',
    `total_stock`  INT            NOT NULL DEFAULT 1 COMMENT '初始总库存',
    `stock`        INT            NOT NULL DEFAULT 1 COMMENT '当前剩余库存',
    `price`        DECIMAL(10, 2) NOT NULL COMMENT '价格(元)',
    `version`      INT            NOT NULL DEFAULT 0 COMMENT '乐观锁版本号',
    `created_at`   DATETIME       NOT NULL DEFAULT CURRENT_TIMESTAMP,
    `updated_at`   DATETIME       NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    PRIMARY KEY (`id`),
    UNIQUE KEY `uk_venue_court_date_hour` (`venue_id`, `court_no`, `slot_date`, `start_hour`),
    KEY `idx_venue_date` (`venue_id`, `slot_date`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='场地时段库存表';

-- 预约订单主表
CREATE TABLE IF NOT EXISTS `tb_booking_order` (
    `id`           BIGINT         NOT NULL COMMENT '分布式订单ID',
    `user_id`      BIGINT         NOT NULL COMMENT '用户ID',
    `venue_id`     BIGINT         NOT NULL COMMENT '场馆ID',
    `court_no`     INT            NOT NULL COMMENT '场地编号',
    `slot_date`    DATE           NOT NULL COMMENT '预约日期',
    `slot_count`   TINYINT        NOT NULL COMMENT '预约小时数(1或2)',
    `total_amount` DECIMAL(10, 2) NOT NULL COMMENT '订单金额',
    `status`       TINYINT        NOT NULL DEFAULT 1 COMMENT '1已确认 2已取消',
    `created_at`   DATETIME       NOT NULL DEFAULT CURRENT_TIMESTAMP,
    `updated_at`   DATETIME       NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    PRIMARY KEY (`id`),
    KEY `idx_user_created` (`user_id`, `created_at`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='预约订单主表';

-- 预约订单明细表（唯一索引兜底：防止同一用户同一时段重复预约）
CREATE TABLE IF NOT EXISTS `tb_booking_order_item` (
    `id`         BIGINT         NOT NULL AUTO_INCREMENT,
    `order_id`   BIGINT         NOT NULL COMMENT '订单ID',
    `user_id`    BIGINT         NOT NULL COMMENT '用户ID',
    `slot_id`    BIGINT         NOT NULL COMMENT '时段ID',
    `venue_id`   BIGINT         NOT NULL COMMENT '场馆ID',
    `court_no`   INT            NOT NULL COMMENT '场地编号',
    `slot_date`  DATE           NOT NULL COMMENT '预约日期',
    `start_hour` TINYINT        NOT NULL COMMENT '开始小时',
    `price`      DECIMAL(10, 2) NOT NULL COMMENT '单价',
    `status`     TINYINT        NOT NULL DEFAULT 1 COMMENT '1有效 2已取消',
    -- 生成列：仅有效明细为 1，已取消为 NULL；MySQL 唯一索引允许多个 NULL，
    -- 因此「同一用户同一时段」同一时刻只能有 1 条有效记录，但取消后可重新预约（保留历史取消记录）。
    `active_flag` TINYINT       GENERATED ALWAYS AS (IF(`status` = 1, 1, NULL)) STORED COMMENT '有效标记(生成列)',
    `created_at` DATETIME       NOT NULL DEFAULT CURRENT_TIMESTAMP,
    PRIMARY KEY (`id`),
    UNIQUE KEY `uk_user_slot_active` (`user_id`, `slot_id`, `active_flag`),
    KEY `idx_order_id` (`order_id`),
    KEY `idx_slot_status` (`slot_id`, `status`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='预约订单明细表';

-- 约球动态表（配合 Redis ZSet 收件箱滚动分页）
CREATE TABLE IF NOT EXISTS `tb_feed_post` (
    `id`         BIGINT       NOT NULL AUTO_INCREMENT COMMENT '动态ID',
    `user_id`    BIGINT       NOT NULL COMMENT '发布者ID',
    `venue_id`   BIGINT       NOT NULL COMMENT '场馆ID',
    `title`      VARCHAR(120) NOT NULL COMMENT '标题',
    `content`    VARCHAR(500) NOT NULL COMMENT '内容',
    `created_at` DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP,
    PRIMARY KEY (`id`),
    KEY `idx_created` (`created_at`),
    KEY `idx_venue_created` (`venue_id`, `created_at`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='约球动态表';

-- 关注关系表（用于推送约球动态到粉丝 ZSet 收件箱）
CREATE TABLE IF NOT EXISTS `tb_user_follow` (
    `id`         BIGINT   NOT NULL AUTO_INCREMENT,
    `user_id`    BIGINT   NOT NULL COMMENT '关注者ID',
    `target_id`  BIGINT   NOT NULL COMMENT '被关注者ID',
    `created_at` DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
    PRIMARY KEY (`id`),
    UNIQUE KEY `uk_user_target` (`user_id`, `target_id`),
    KEY `idx_target` (`target_id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='用户关注关系表';

-- 初始化示例数据（幂等插入）
INSERT IGNORE INTO `tb_venue` (`id`, `name`, `city`, `address`, `longitude`, `latitude`, `open_hours`, `price_per_hr`, `phone`, `status`) VALUES
(1, '南京奥体中心羽毛球馆', '南京', '建邺区江东中路222号', 118.723500, 32.008500, '08:00-22:00', 80.00, '025-86690001', 1),
(2, '玄武湖畔羽动空间',     '南京', '玄武区龙蟠路100号',   118.803200, 32.065800, '09:00-22:30', 65.00, '025-86690002', 1),
(3, '江宁大学城飞羽馆',     '南京', '江宁区龙眠大道180号', 118.878000, 31.922500, '08:30-23:00', 55.00, '025-86690003', 1),
(4, '静安体育中心羽毛球馆', '上海', '静安区汶水路116号',   121.448600, 31.294300, '07:30-22:30', 100.00, '021-66690001', 1);

-- 预置当日及次日场地库存（18:00-22:00，适合单小时与连续 2 小时抢场测试；压测可通过接口重置）
INSERT IGNORE INTO `tb_court_slot` (`venue_id`, `court_no`, `slot_date`, `start_hour`, `end_hour`, `total_stock`, `stock`, `price`) VALUES
(1, 1, CURDATE(), 18, 19, 100, 100, 80.00),
(1, 1, CURDATE(), 19, 20, 100, 100, 80.00),
(1, 1, CURDATE(), 20, 21, 100, 100, 90.00),
(1, 1, CURDATE(), 21, 22, 100, 100, 90.00),
(1, 2, CURDATE(), 18, 19, 50,  50,  80.00),
(1, 2, CURDATE(), 19, 20, 50,  50,  80.00),
(2, 1, CURDATE(), 19, 20, 20,  20,  65.00),
(2, 1, CURDATE(), 20, 21, 20,  20,  65.00);

INSERT IGNORE INTO `tb_user_follow` (`user_id`, `target_id`) VALUES
(1002, 1001),
(1003, 1001),
(1004, 1001);

INSERT IGNORE INTO `tb_feed_post` (`id`, `user_id`, `venue_id`, `title`, `content`) VALUES
(1, 1001, 1, '今晚19点奥体双打缺1人', '中羽3.5级左右，AA场费，已有3人。'),
(2, 1001, 2, '周末玄武湖晨练局',     '周六早9点两小时，欢迎新球友。');

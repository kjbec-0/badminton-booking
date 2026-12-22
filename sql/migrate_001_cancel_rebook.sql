-- 迁移脚本：已按旧版 init.sql 建表的库执行一次即可（新库直接执行 init.sql 无需本脚本）。
-- 目的：把 uk_user_slot_active 从 (user_id, slot_id) 调整为 (user_id, slot_id, active_flag)，
--       使「取消后重新预约同一时段」不再触发唯一键冲突，同时仍保证同一用户同一时段至多 1 条有效明细。
USE `badminton_booking`;

ALTER TABLE `tb_booking_order_item`
    ADD COLUMN `active_flag` TINYINT GENERATED ALWAYS AS (IF(`status` = 1, 1, NULL)) STORED
        COMMENT '有效标记(生成列)' AFTER `status`,
    DROP INDEX `uk_user_slot_active`,
    ADD UNIQUE KEY `uk_user_slot_active` (`user_id`, `slot_id`, `active_flag`);

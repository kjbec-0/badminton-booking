-- 原子抢场 Lua 脚本（支持 1 小时或连续 2 小时原子校验与扣减）
-- 将「重复预约校验 → 全时段库存校验 → 原子扣减 → 已购标记 → Redis Stream 投递」压缩为 1 次 Redis 往返。
--
-- KEYS 约定（假设 n = slotCount，n >= 1）：
--   KEYS[1..n]         = slot:stock:{slotId}      (string 整数库存)
--   KEYS[n+1..2n]      = slot:booked:{slotId}     (set 已预约用户ID)
--   KEYS[2n+1]         = stream:booking:orders    (stream 订单消息队列)
--
-- ARGV 约定：
--   ARGV[1] = slotCount
--   ARGV[2] = orderId
--   ARGV[3] = userId
--   ARGV[4] = venueId
--   ARGV[5] = courtNo
--   ARGV[6] = slotDate
--   ARGV[7] = slotIdsCsv  (如 "1,2")
--
-- 返回值：
--   0 = 抢场成功（已原子扣减并写入 Stream）
--   1 = 任一时段库存不足（整体失败，零脏写）
--   2 = 重复预约（用户已抢过其中任一时段）

local n = tonumber(ARGV[1])
local orderId = ARGV[2]
local userId = ARGV[3]
local venueId = ARGV[4]
local courtNo = ARGV[5]
local slotDate = ARGV[6]
local slotIdsCsv = ARGV[7]
local streamKey = KEYS[2 * n + 1]

-- 阶段一：全量只读校验（任一时段不满足立即返回，保证“只订到一半”不会发生）
for i = 1, n do
    local stockKey = KEYS[i]
    local bookedKey = KEYS[n + i]

    -- 1. 重复预约校验
    if redis.call('SISMEMBER', bookedKey, userId) == 1 then
        return 2
    end

    -- 2. 库存校验（未预热视为 0）
    local stockVal = redis.call('GET', stockKey)
    if (not stockVal) or (tonumber(stockVal) <= 0) then
        return 1
    end
end

-- 阶段二：原子扣减 + 标记已购 + 投递 Stream 消息
for i = 1, n do
    local stockKey = KEYS[i]
    local bookedKey = KEYS[n + i]
    redis.call('DECR', stockKey)
    redis.call('SADD', bookedKey, userId)
end

redis.call('XADD', streamKey, '*',
    'orderId', orderId,
    'userId', userId,
    'venueId', venueId,
    'courtNo', courtNo,
    'slotDate', slotDate,
    'slotIds', slotIdsCsv
)

return 0

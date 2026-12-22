-- 原子取消预约归还库存 Lua 脚本（与 booking_grab.lua 成对）
-- 保证「移除用户已购标记 → 恢复 Redis 库存」在单次原子操作中完成，防止并发双退或库存虚高。
--
-- KEYS 约定（假设 n = slotCount）：
--   KEYS[1..n]      = slot:stock:{slotId}
--   KEYS[n+1..2n]   = slot:booked:{slotId}
--
-- ARGV 约定：
--   ARGV[1] = slotCount
--   ARGV[2] = userId
--
-- 返回值：已实际释放的时段数量（正常应等于 n）

local n = tonumber(ARGV[1])
local userId = ARGV[2]
local released = 0

for i = 1, n do
    local stockKey = KEYS[i]
    local bookedKey = KEYS[n + i]
    if redis.call('SREM', bookedKey, userId) == 1 then
        redis.call('INCR', stockKey)
        released = released + 1
    end
end

return released

-- 安全释放分布式锁：仅当锁 value 匹配当前线程/请求 token 时才删除，防止误删他人锁
if redis.call('GET', KEYS[1]) == ARGV[1] then
    return redis.call('DEL', KEYS[1])
end
return 0

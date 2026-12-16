if ARGV[2] == 'reset' then
    redis.call('SET', KEYS[1], ARGV[3])
    redis.call('SREM', KEYS[2], ARGV[1])
    return 1
end

local stock = redis.call('GET', KEYS[1])
if not stock or not string.match(stock, '^%d+$') then return -1 end
if redis.call('SISMEMBER', KEYS[2], ARGV[1]) == 0 then return 0 end

redis.call('INCR', KEYS[1])
-- A duplicate in MySQL means the user already owns this coupon.
if ARGV[2] ~= '1' then
    redis.call('SREM', KEYS[2], ARGV[1])
end
return 1

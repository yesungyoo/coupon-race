local user = ARGV[1]
if redis.call('SISMEMBER', KEYS[3], user) == 1 then return -3 end
if redis.call('SISMEMBER', KEYS[2], user) == 1 then return -2 end

local stock = redis.call('GET', KEYS[1])
if not stock then return -4 end
if tonumber(stock) <= 0 then return -1 end

local remaining = redis.call('DECR', KEYS[1])
redis.call('SADD', KEYS[2], user)
return remaining

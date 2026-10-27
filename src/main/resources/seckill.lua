--[[-- 1.参数列表
-- 1.1.优惠券id
local voucherId = ARGV[1]
-- 1.2.用户id
local userId = ARGV[2]
-- 1.3.订单id
local orderId = ARGV[3]]

--[[--2.数据key
--2.1.库存key
local stockKey = 'seckill:stock:' .. voucherId
-- 2.2.订单key
local orderKey = 'seckill:order:' .. voucherId]]


--3.
--3.1 是否有库存（key 不存在时 GET 返回 false，需先判空）
local stock = tonumber(redis.call("GET", KEYS[1]))
if (stock == nil or stock <= 0) then
    return 1
end
--3.2 是否是重复下单
if (redis.call("SISMEMBER",KEYS[2],ARGV[2])==1) then
    return 2
end

--3.3 库存减一
redis.call("INCRBY",KEYS[1],-1)
--3.4 下单保存用户  SADD orderKey userId
redis.call("SADD",KEYS[2],ARGV[2])

return 0

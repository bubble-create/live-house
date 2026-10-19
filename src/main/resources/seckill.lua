-- 1.参数列表
-- 1.1.优惠券id
local voucherId = ARGV[1]
-- 1.2.用户id
local userId = ARGV[2]
-- 1.3.订单id
local orderId = ARGV[3]

--2.数据key
-- 2.1.库存key
local stockKey = 'seckill:stock:' .. voucherId
-- 2.2.订单key
local orderKey = 'seckill:order:' .. voucherId


--3.
--3.1 是否有库存
if(tonumber(redis.call("GET",stockKey))<=0) then
    return 1
end
--3.2 是否是重复下单
if (redis.call("sismember",orderKey,userId)==1) then
    return 2
end

--3.1.2 库存减一
redis.call("incrby",stockKey,-1)
--下单保存用户  sADD orderKey userId
redis.call("sadd",orderKey,userId)
--发送消息到队列中 XADD stream.orders(队列名称) * k1 v1 k2 v2
redis.call('xadd' ,'stream.orders','*','userId',userId,'voucherId',voucherId,'id',orderId )
return 0

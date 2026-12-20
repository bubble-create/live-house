-- 店铺类型多级缓存查询（店铺类型几乎不变，适合 OpenResty 本地缓存）
-- 链路：lua_shared_dict(本地缓存) -> Redis List -> Java 后端
local shop_cache = ngx.shared.shop_cache
local local_key = "shop-type:list"
local cached = shop_cache:get(local_key)
if cached then
    return ngx.say(cached)
end

-- 查 Redis List（key 与 RedisConstants.CACHE_SHOP_TYPE_KEY 一致）
local redis = require "resty.redis"
local red = redis:new()
red:set_timeouts(1000, 1000, 1000)
local ok, err = red:connect("127.0.0.1", 6379)
if ok then
    local list = red:lrange("cache:shopType:", 0, -1)
    if list and #list > 0 then
        local json = "[" .. table.concat(list, ",") .. "]"
        shop_cache:set(local_key, json, 30)
        red:set_keepalive(10000, 100)
        return ngx.say(json)
    end
    red:set_keepalive(10000, 100)            -- 10s 连接超时，100 个连接
else
    ngx.log(ngx.ERR, "redis connect failed: ", err)
end

-- Redis 也未命中：转发 Java 后端（Java 端负责 Redis 回源 + MySQL 兜底）
local resp = ngx.location.capture("/internal/shop-type/list")
if resp.status == 200 then
    shop_cache:set(local_key, resp.body, 30)
end
ngx.status = resp.status
ngx.say(resp.body)

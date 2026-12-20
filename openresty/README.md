# OpenResty 多级缓存部署说明

本目录是简历中「查询优化：OpenResty → Redis → MySQL 多级缓存」这条里的 **OpenResty 层**，部署在 Nginx 侧，不属于 Spring Boot 项目内部。

## 完整链路

```
用户请求 /api/shop-type/list
      │
      ▼
OpenResty (Nginx)
   ├─ ① lua_shared_dict 本地缓存（nginx 内存）
   ├─ ② resty.redis 查 Redis List
   └─ ③ 都 miss → 转发 Java 后端
                 Java 端：Redis List 缓存 → MySQL
```

> 说明：店铺类型「几乎不变」，适合 OpenResty 本地缓存；店铺详情「热点集中、会变更」，走 Java 端 Redis 逻辑过期（由 `ShopWarmUp` 预热 + `CacheClient.queryWithLogicalExpire` 承担），不放 Nginx 缓存，避免陈旧。

## 前置条件

1. 已安装 **OpenResty**（内置 `lua-resty-redis`、`lua_shared_dict`）
2. Redis 已启动（默认 `127.0.0.1:6379`）
3. Java 后端已启动（本项目默认端口 `8081`）

## 部署步骤

1. 把本目录整个拷贝到 OpenResty 安装目录（如 `/usr/local/openresty/`）。
2. 确认 `nginx.conf` 里的两处配置与你环境一致：
   - `upstream backend` 里的 `server 127.0.0.1:8081` → 改成你的 Java 后端地址
   - `shop_type.lua` 里的 `red:connect("127.0.0.1", 6379)` → 改成你的 Redis 地址
3. 启动/重载：
   ```bash
   nginx -c /usr/local/openresty/nginx.conf   # 或 openresty -c ...
   nginx -s reload
   ```
4. 验证：`curl http://localhost/api/shop-type/list`

## 关键约定

| 项 | 约定 |
|---|---|
| 前端请求路径 | `/api/shop-type/list` |
| Nginx 本地缓存 key | `shop-type:list`（存于 `lua_shared_dict shop_cache`） |
| Redis key | `cache:shopType:`（与 `RedisConstants.CACHE_SHOP_TYPE_KEY` 一致，List 结构） |
| 转发到 Java 的内部 location | `/internal/shop-type/list` → `proxy_pass http://backend/shop-type/list` |

## 注意事项

- `shop_type.lua` 命中 Redis 时把 List 拼成 JSON 数组直接返回；miss 时返回 Java 后端完整响应体（`Result` 包装）。若两者格式不一致，请统一（建议前端兼容两种格式，或让 Nginx 缓存层只缓存 Java 完整响应）。
- 店铺类型 Redis 数据由 Java 端 `ShopTypeServiceImpl` 首次查询时回源写入；Nginx 层只做「缓存优先 + 兜底回源」，保持脚本简单。

# Live House · 本地生活探索社区

基于 Spring Boot 和 Redis 的本地生活社区后端，提供商户查询、附近商户检索、探店笔记、点赞关注、签到和优惠券秒杀。项目重点优化高并发下单与热点查询，并处理异步下单后的部分投递和消费异常。

**技术栈**　Java 8 · Spring Boot 2.3 · MyBatis-Plus · MySQL · Redis · RabbitMQ · Redisson · OpenResty

## 核心设计

### 秒杀下单

同步下单时，大量请求会争抢同一条库存记录。项目先在 Redis 中拦截库存不足和重复购买的请求，再通过 RabbitMQ 缓冲数据库写入压力。

```mermaid
flowchart LR
    A["秒杀请求"] --> B["Redis Lua 校验资格并预扣库存"]
    B --> C["投递 RabbitMQ"]
    C --> D["接口返回订单 ID"]
    C --> E["消费者获取 Redisson 用户锁"]
    E --> F["MySQL 事务内查重、条件扣库存、创建订单"]
    F --> G["事务提交后 ACK"]
```

接口返回订单 ID 时，订单可能仍在处理。消费者落库后，订单初始状态为未支付。数据库通过 `stock > 0` 条件扣减保护最终库存，库存扣减与订单插入在同一个事务内完成。

### 消息可靠性

生产端通过同步发送异常、Publisher Confirm 和 Return 回调处理投递失败，尝试恢复 Redis 预扣库存和购买标记。消费端在事务提交后手动 ACK，收到已创建订单的重复消息时直接确认。获取锁失败时重新入队，库存不足等失败消息进入死信队列。

当前 Redis 预扣与 MQ 投递之间仍有宕机窗口，库存补偿尚未实现订单级幂等，死信队列用于保留失败消息供排查。

### 多级缓存

| 场景 | 处理方式 | 收益与取舍 |
| --- | --- | --- |
| 商户分类 | OpenResty 共享内存（30 秒）→ Redis → Spring Boot / MySQL | 分类变化少，网关命中时直接返回，减少 Redis 和 Java 服务请求 |
| 热点商户详情 | 启动预热 → Redis 逻辑过期 → 互斥锁控制异步重建 | 逻辑过期期间可返回旧数据，减少集中回源。当前详情读取依赖预热，缓存键缺失时没有自动回源 |

关注动态使用 Redis ZSet 保存用户收件箱，通过时间戳和累计偏移量处理滚动分页。附近商户按类型建立 Redis GEO 索引，签到使用 Redis Bitmap 记录当月每日状态。

## 本地运行

1. 准备 JDK 8、Maven、MySQL、Redis（6.2 或以上，用于 GEOSEARCH）和 RabbitMQ。OpenResty 可在验证网关缓存时单独配置。
2. 在 MySQL 新建本地 `hmdp` 数据库，选中该库后导入 [初始化脚本](src/main/resources/db/hmdp.sql)。脚本会删除并重建同名表，请在本地空库执行。
3. 复制配置模板，并将 MySQL、Redis、RabbitMQ 的连接参数改为本地配置。通过环境变量 `DB_PASSWORD` 配置 MySQL 密码，用户名可通过 `DB_USERNAME` 修改。RabbitMQ 账号需有对应虚拟主机权限。

   ```powershell
   Copy-Item src/main/resources/application.example.yaml src/main/resources/application.yaml
   ```

4. 秒杀消费者使用手动 ACK。在本地 `application.yaml` 的 `spring.rabbitmq.listener.simple` 下添加 `acknowledge-mode: manual`。Redisson 默认连接 `127.0.0.1:6379`，使用其他 Redis 地址时同步调整 [RedissonConfig.java](src/main/java/com/hmdp/config/RedissonConfig.java)。
5. 启动后端，并访问商户分类接口验证基础链路。

   ```powershell
   mvn spring-boot:run
   ```

   在另一个终端执行：

   ```powershell
   Invoke-RestMethod http://localhost:8081/shop-type/list
   ```

要验证附近商户查询，可在本地执行 `HmDianPingApplicationTests#addShop`，将商户坐标导入 Redis。OpenResty 的启动与路由配置见 [网关部署说明](openresty/README.md)。

## 主要接口

以下路径直接请求 Spring Boot，默认端口为 `8081`。登录后，将返回的 Token 放入 `Authorization` 请求头。

| 方法 | 路径 | 用途 |
| --- | --- | --- |
| POST | `/user/code`、`/user/login` | 获取验证码、登录 |
| GET | `/shop-type/list`、`/shop/{id}` | 查询商户分类、商户详情 |
| GET | `/shop/of/type` | 按分类查询商户，传入 `x` 和 `y` 时按地理范围筛选 |
| GET | `/blog/hot`、`/blog/of/follow` | 热门笔记、关注动态 |
| GET | `/voucher/list/{shopId}` | 查询商户优惠券 |
| POST | `/voucher-order/seckill/{id}` | 提交秒杀请求 |
| POST / GET | `/user/sign`、`/user/sign/count` | 签到、查询从当天起连续签到天数 |

## 目录结构

```text
src/main/java/com/hmdp/    接口、业务逻辑、数据访问与中间件配置
src/main/resources/db/    MySQL 初始化脚本
src/main/resources/       配置模板、秒杀 Lua 脚本与 Mapper XML
src/test/                 本地测试与 GEO 数据初始化
openresty/                网关缓存配置与部署说明
```

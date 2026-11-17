package com.hmdp.service.impl;

import ch.qos.logback.core.util.TimeUtil;
import cn.hutool.core.bean.BeanUtil;
import cn.hutool.db.nosql.redis.RedisDS;
import cn.hutool.json.JSONUtil;
import com.hmdp.config.RabbitMQConfig;
import com.hmdp.dto.Result;
import com.hmdp.entity.SeckillVoucher;
import com.hmdp.entity.VoucherOrder;
import com.hmdp.exception.SeckillException.BizException;
import com.hmdp.exception.SeckillException.RetryableException;
import com.hmdp.mapper.VoucherOrderMapper;
import com.hmdp.service.ISeckillVoucherService;
import com.hmdp.service.IVoucherOrderService;
import com.baomidou.mybatisplus.extension.service.impl.ServiceImpl;
import com.hmdp.utils.RedisIdWork;
import com.hmdp.utils.SeckillCorrelationData;
import com.hmdp.utils.SimpleRedisLock;
import com.hmdp.utils.UserHolder;
import lombok.extern.slf4j.Slf4j;
import org.redisson.api.RLock;
import org.redisson.api.RedissonClient;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.aop.framework.AopContext;
import org.springframework.core.io.ClassPathResource;
import org.springframework.data.redis.connection.stream.*;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import javax.annotation.PostConstruct;
import javax.annotation.Resource;
import java.time.Duration;
import java.time.LocalDateTime;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.locks.Lock;

/**
 * <p>
 *  服务实现类
 * </p>
 *
 * @author 虎哥
 * @since 2021-12-22
 */
@Slf4j
@Service
public class VoucherOrderServiceImpl extends ServiceImpl<VoucherOrderMapper, VoucherOrder> implements IVoucherOrderService {

    @Resource
    private ISeckillVoucherService seckillVoucherService;

    @Resource
    private RedisIdWork redisIdWork;

    @Resource
    StringRedisTemplate stringRedisTemplate;

    @Resource
    RedissonClient redissonClient;

    @Resource
    RabbitTemplate rabbitTemplate;



    //加载lua脚本
    private static final DefaultRedisScript<Long> UNLOCK_SCRIPT;

    static {
        UNLOCK_SCRIPT = new DefaultRedisScript<>();
        UNLOCK_SCRIPT.setLocation(new ClassPathResource("seckill.lua"));
        UNLOCK_SCRIPT.setResultType(Long.class);
    }


    @Override
    public Result seckillVoucher(Long voucherId) {
        Long id = UserHolder.getUser().getId();
        long orderId = redisIdWork.nextId("order");

       String stockKey="seckill:stock:"+voucherId;
       String orderKey="seckill:order:"+voucherId;
        //1.执行lua脚本
        Long result = stringRedisTemplate.execute(
                UNLOCK_SCRIPT,
                Arrays.asList(stockKey,orderKey),   //key的list表
                voucherId.toString(), id.toString()  //argv的list表
        );


        // 2. 根据 Lua 脚本返回值判断
        if (result == null) {
            return Result.fail("系统异常");
        }
        if (result == 1) {
            return Result.fail("库存不足");
        }
        if (result == 2) {
            return Result.fail("请勿重复下单");
        }

        Long userId = UserHolder.getUser().getId();
        // 3.发送消息到 MQ，异步创建订单（慢路径：耗时 DB 操作全部后移）
        try {
            VoucherOrder message = new VoucherOrder ();
            message.setId(orderId);
            message.setVoucherId(voucherId);
            message.setUserId(userId);
            // 携带上下文，供 confirm / return 回调异步失败时精准回滚
            SeckillCorrelationData correlationData = new SeckillCorrelationData(orderId, voucherId, userId);
            rabbitTemplate.convertAndSend(
                RabbitMQConfig.SECKILL_EXCHANGE,
                RabbitMQConfig.SECKILL_KEY,
                message,
                correlationData);
            } catch (Exception e) { // 3.1 发 MQ 同步失败：回滚 Redis 预扣，避免"扣了库存却没有订单"
            stringRedisTemplate.opsForValue().increment( "seckill:stock:" + voucherId);
            stringRedisTemplate.opsForSet().remove( "seckill:order:" + voucherId, userId.toString());
            log.error( "发送秒杀消息到 MQ 失败, orderId: {}" , orderId, e);
            return Result.fail( "系统繁忙，请稍后重试" );
            }

//3.返回订单id
        return Result.ok(orderId);
    }



    public void handleVoucherOrder(VoucherOrder voucherOrder) {
        Long userId = voucherOrder.getUserId();
        //用redisson分布式锁，万一redis数据和数据库数据不一致
        RLock lock = redissonClient.getLock("lock:order:" + userId.toString());
        boolean success ;
        try {
            // 不要用无参 tryLock()，它会立即返回；给个等待时间提高成功率
            success = lock.tryLock(3, TimeUnit.SECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new RetryableException("获取锁被中断", e);
        }
        if (!success) {
            // 关键：抛出异常，让消费者 NACK 并重回队列重试，而不是静默返回
            throw new RetryableException("获取订单锁失败, userId=" + userId);
        }
        try {
            // 获取当前代理对象，保证 createVoucherOrder 上的 @Transactional 生效
            // （消费者线程没有 HTTP 入口的 AopContext 上下文，必须在这里自行获取）
            ((IVoucherOrderService) AopContext.currentProxy()).createVoucherOrder(voucherOrder);
        } finally {
            //一定要释放锁
            lock.unlock();
        }
    }


    @Transactional
    public void createVoucherOrder(VoucherOrder voucherOrder) {
        Long userId = voucherOrder.getUserId();

        //**********************查询这个用户之前是否买过一次
        int count = query().eq("user_id", userId).eq("voucher_id", voucherOrder.getVoucherId()).count();

        if (count > 0) {
            //不用抛异常，直接ACK就当处理成功了，反正也买过了，而且也没有重复扣库存
            log.error("不可重复购买");
            return;
        }

        //4.有库存就扣减库存。创建订单  返回订单id*********************
        boolean success = seckillVoucherService.update()
                .setSql("stock=stock-1")
                .eq("voucher_id", voucherOrder.getVoucherId())
                //再次判断库存是否大于零
                .gt("stock", 0)
                .update();
        if(!success){
            // 业务失败：库存不足，不应重试，抛业务异常让消费者 ACK/进死信
            throw new BizException("库存不足，抢购失败, order=" + voucherOrder);
        }

        //创建订单
        save(voucherOrder);


    }



}

package com.hmdp.task;

import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import com.hmdp.entity.SeckillVoucher;
import com.hmdp.service.ISeckillVoucherService;
import com.hmdp.utils.RedisConstants;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.CommandLineRunner;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Component;

import javax.annotation.Resource;
import java.time.LocalDateTime;
import java.util.List;

/**
 * ClassName: SeckillStockWarmUp
 * Description: 项目启动时预热秒杀库存到 Redis，避免首个请求打到 Lua 脚本时库存 key 不存在
 *
 * @Author 小卜
 * @Create 2026/10/26
 * @Version 1.0
 */
@Slf4j
@Component
public class SeckillStockWarmUp implements CommandLineRunner {

    @Resource
    private ISeckillVoucherService seckillVoucherService;

    @Resource
    private StringRedisTemplate stringRedisTemplate;

    @Override
    public void run(String... args) {
        LocalDateTime now = LocalDateTime.now();
        List<SeckillVoucher> vouchers = seckillVoucherService.list(
                new QueryWrapper<SeckillVoucher>()
                        .ge("end_time", now));

        int written = 0;
        for (SeckillVoucher voucher : vouchers) {
            String stockKey = RedisConstants.SECKILL_STOCK_KEY + voucher.getVoucherId();
            // setIfAbsent（SET NX）：key 已存在则跳过，服务重启时不会把已扣减的库存重置回原值
            Boolean ok = stringRedisTemplate.opsForValue()
                    .setIfAbsent(stockKey, voucher.getStock().toString());
            if (Boolean.TRUE.equals(ok)) {
                written++;
            }
        }
        log.info("秒杀库存预热完成:新写入 Redis 库存 key {} 个", written);
    }
}

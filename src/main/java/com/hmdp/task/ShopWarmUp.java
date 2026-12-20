package com.hmdp.task;

import com.hmdp.entity.Shop;
import com.hmdp.service.IShopService;
import com.hmdp.utils.CacheClient;
import com.hmdp.utils.RedisConstants;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.CommandLineRunner;
import org.springframework.stereotype.Component;

import javax.annotation.Resource;
import java.util.List;
import java.util.concurrent.TimeUnit;

/**
 * ClassName: ShopWarmUp
 * Description: 项目启动时把店铺预热到 Redis（逻辑过期），
 *              逻辑过期方案要求缓存常驻，否则首次查询 miss 会返回空。
 *
 * @Author 小卜
 * @Create 2026/12/15
 * @Version 1.0
 */
@Slf4j
@Component
public class ShopWarmUp implements CommandLineRunner {

    @Resource
    private IShopService shopService;

    @Resource
    private CacheClient cacheClient;

    @Override
    public void run(String... args) {
        List<Shop> shops = shopService.list();
        for (Shop shop : shops) {
            // 写入 RedisData（data + 逻辑过期时间），key 与 queryShopById 读取的 key 一致
            cacheClient.setWithLogicalExpire(
                    RedisConstants.CACHE_SHOP_KEY + shop.getId(),
                    shop,
                    RedisConstants.CACHE_SHOP_TTL,
                    TimeUnit.MINUTES);
        }
        log.info("店铺预热完成，共写入 {} 个店铺到 Redis（逻辑过期）", shops.size());
    }
}

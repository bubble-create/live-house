package com.hmdp;

import com.hmdp.dto.Result;
import com.hmdp.entity.Shop;
import com.hmdp.service.IShopService;
import com.hmdp.service.impl.ShopServiceImpl;
import com.hmdp.utils.CacheClient;
import com.hmdp.utils.RedisConstants;
import com.hmdp.utils.RedisIdWork;
import com.hmdp.utils.SystemConstants;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.data.geo.Point;
import org.springframework.data.redis.connection.RedisGeoCommands;
import org.springframework.data.redis.core.StringRedisTemplate;

import javax.annotation.Resource;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.stream.Collectors;

@SpringBootTest
class HmDianPingApplicationTests {

/*    @Resource
    ShopServiceImpl shopService;*/

    @Resource
    CacheClient cacheClient;

    @Resource
    IShopService shopService;

    @Resource
    StringRedisTemplate stringRedisTemplate;


    @Resource
    private RedisIdWork redisIdWork;

    private ExecutorService es = Executors.newFixedThreadPool(500);


    /*void testShop() {

        //缓存击穿问题，提前数据预热
        Shop shop=shopService.getById(1L);
        cacheClient.setWithLogicalExpire(RedisConstants.CACHE_SHOP_KEY+1L,shop,10L, TimeUnit.SECONDS);
    }*/


   /* @Test
    void testIdWorker() throws InterruptedException {
        CountDownLatch latch = new CountDownLatch(300);

        Runnable task = () -> {
            for (int i = 0; i < 100; i++) {
                long id = redisIdWork.nextId("order");
                System.out.println("id = " + id);
            }
            latch.countDown();
        };
        long begin = System.currentTimeMillis();

        for (int i = 0; i < 300; i++) {
            es.submit(task);
        }
        //计数归零后，await() 返回，主线程继续执行，记录结束时间并打印总耗时
        latch.await();

        long end = System.currentTimeMillis();
        System.out.println("time = " + (end - begin));
    }*/

    @Test
    public void addShop(){
        //1.查询店铺、
        List<Shop> shops = shopService.list();


        //2.分组（typeshop）
        Map<Long, List<Shop>> collect = shops.stream().collect(Collectors.groupingBy(Shop::getTypeId));

        //3.存入redis（存shopId）


        for (Map.Entry<Long, List<Shop>> entry : collect.entrySet()) {
            List<Shop> singleShops = entry.getValue();

            List<RedisGeoCommands.GeoLocation<String>> locations=new ArrayList<>(singleShops.size());
            //每个entry的key都是前缀加shopTypeId
            String key=RedisConstants.SHOP_GEO_KEY+entry.getKey();

            for (Shop shop : singleShops) {
                locations.add(new RedisGeoCommands.GeoLocation<>(shop.getId().toString(), new Point(shop.getX(),shop.getY())));
            }

            stringRedisTemplate.opsForGeo().add(key,locations);

        }

        System.out.println("店铺信息已添加完毕");


    }
}

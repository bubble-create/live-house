package com.hmdp.service.impl;

import cn.hutool.core.util.BooleanUtil;
import cn.hutool.core.util.StrUtil;
import cn.hutool.json.JSONObject;
import cn.hutool.json.JSONUtil;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.hmdp.dto.Result;
import com.hmdp.entity.Shop;
import com.hmdp.mapper.ShopMapper;
import com.hmdp.service.IShopService;
import com.baomidou.mybatisplus.extension.service.impl.ServiceImpl;
import com.hmdp.utils.*;
import jodd.util.StringUtil;
import org.springframework.data.geo.Distance;
import org.springframework.data.geo.GeoResult;
import org.springframework.data.geo.GeoResults;
import org.springframework.data.redis.connection.RedisGeoCommands;
import org.springframework.data.redis.core.RedisTemplate;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.domain.geo.GeoReference;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import javax.annotation.Resource;
import javax.swing.text.html.FormSubmitEvent;
import java.time.LocalDateTime;
import java.util.*;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import com.hmdp.utils.CacheClient;
/**
 * <p>
 *  服务实现类
 * </p>
 *
 * @author 虎哥
 * @since 2021-12-22
 */
@Service
public class ShopServiceImpl extends ServiceImpl<ShopMapper, Shop> implements IShopService {

    @Resource
    StringRedisTemplate stringRedisTemplate;

    @Resource
    CacheClient cacheClient;


    private static final ExecutorService CACHE_REBUILD_EXECUTOR =
            Executors.newFixedThreadPool(10);

    /**
     * 查询店铺信息
     * @param id
     * @return
     */

    @Override
    public Result queryShopById(Long id){
        //解决缓存穿透问题（在redis中存null值（带引号）
       /* return queryPassThrough(id);*/
        Shop shop=cacheClient.queryWithLogicalExpire(RedisConstants.CACHE_SHOP_KEY,id,Shop.class,this::getById,RedisConstants.CACHE_SHOP_TTL,TimeUnit.MINUTES);

        //互斥锁解决缓存击穿
        /*Shop shop= queryWithMutex(id);*/

        //逻辑过期解决缓存击穿

/*
        Shop shop= cacheClient.queryWithLogicalExpire(RedisConstants.CACHE_SHOP_KEY,id,Shop.class,this::getById,10L,TimeUnit.SECONDS);
*/

        if(shop==null){
            return Result.fail("店铺信息不存在");
        }
        return Result.ok(shop);
    }


    /*public Shop queryWithLogicExpire(Long id){


        //1.查询redis
        String key=RedisConstants.CACHE_SHOP_KEY + id;
        String shopJson = stringRedisTemplate.opsForValue().get(key);
        Shop shop;
        if(StrUtil.isBlank(shopJson)){
            //如果缓存不存在数据，直接返回空
            return null;
        }

        RedisData redisData=new RedisData();
        redisData=JSONUtil.toBean(shopJson,RedisData.class);
        JSONObject data = (JSONObject) redisData.getData();
        shop=JSONUtil.toBean(data,Shop.class);

            //如果有值，查看是否过期
                 //没过期直接取出
        if(redisData.getExpireTime().isAfter(LocalDateTime.now())){

            return shop;
        }
        try {
            //过期查看互斥锁
            boolean isLock=tryLock(id);
            //有没有锁都返回redis的数据，但有锁开始缓存重建
            if(isLock){
                //开启独立线程，实现缓存重建
                CACHE_REBUILD_EXECUTOR.submit(()->{
                    //重建缓存(从数据库查数据，存入redis)
                    saveShop2Redis(id,20L);

                });
            }



        } catch (Exception e) {
            throw new RuntimeException(e);
        } finally {
            unLock(id);
        }
                return shop;

    }

    public void saveShop2Redis(Long id, Long expireSeconds) {
        // 1. 查询店铺数据
        Shop shop = getById(id);
        // 2. 封装逻辑过期时间
        RedisData redisData = new RedisData();
        redisData.setData(shop);
        redisData.setExpireTime(LocalDateTime.now().plusSeconds(expireSeconds));
        // 3. 写入Redis
        stringRedisTemplate.opsForValue().set(RedisConstants.CACHE_SHOP_KEY + id, JSONUtil.toJsonStr(redisData));
    }


    public Shop queryWithMutex(Long id) {

        //用互斥锁解决缓存击穿问题
        //1.根据id查询redis是否含有缓存信息
        String key=RedisConstants.CACHE_SHOP_KEY + id;
        String shopJson = stringRedisTemplate.opsForValue().get(key);

        Shop shop;

        //2.有缓存信息直接取出(字符串转Shop)
        //idNotBlank(“” null  换行符全都是false)
        if(StrUtil.isNotBlank(shopJson)){
            shop=JSONUtil.toBean(shopJson,Shop.class);
            return shop;
        }

        if(shopJson!=null){//shopJson为空（“”）

            return null;
        }

        try {
            //3.没有（再次拦截，就是为了不让很多个线程同时都访问数据库)
            boolean isLock=tryLock(id);
            //3.1判断是否存在乐观锁
            //3.2存在，就让当前线程休眠   并递归
            if(!isLock){
                Thread.sleep(50);
                queryWithMutex(id);
            }

            //3.3不存在，直接查询数据库
            shop=getById(id);

            //******************判断商铺是否存在
            if(shop==null){
                stringRedisTemplate.opsForValue().set("null","",RedisConstants.CACHE_NULL_TTL,TimeUnit.MINUTES);
                return null;
            }

            //3.1添加到redis(Shop转String)
            String shopJson1 = JSONUtil.toJsonStr(shop);
            stringRedisTemplate.opsForValue().set(key,shopJson1,RedisConstants.CACHE_SHOP_TTL, TimeUnit.MINUTES);
        } catch (InterruptedException e) {
            throw new RuntimeException(e);
        } finally {
            unLock(id);
        }

        return shop;

    }

    public boolean tryLock(Long id){
        Boolean aBoolean = stringRedisTemplate.opsForValue().setIfAbsent(RedisConstants.LOCK_SHOP_KEY + id, "1", 10L, TimeUnit.SECONDS);
        return BooleanUtil.isTrue(aBoolean);
    }

    public void unLock(Long id){
        stringRedisTemplate.delete(RedisConstants.LOCK_SHOP_KEY+id);

    }

    public Shop queryPassThrough(Long id){
        //缓存穿透：解决访问不存在的数据  ------------数据库中不存在把null存入redis

        //更新数据时，实现数据一致性（缓存和数据库）（在更新操作中 先数据库 再缓存）

        //1.根据id查询redis是否含有缓存信息
        String key=RedisConstants.CACHE_SHOP_KEY + id;
        String shopJson = stringRedisTemplate.opsForValue().get(key);

        Shop shop;

        //2.有缓存信息直接取出(字符串转Shop)
        //idNotBlank(“” null  换行符全都是false)
        if(StrUtil.isNotBlank(shopJson)){
            shop=JSONUtil.toBean(shopJson,Shop.class);
            return shop;
        }

        if(shopJson!=null){//shopJson为空（“”）

            return null;
        }

        //3.没有 数据库查找
        shop=getById(id);

        //******************判断商铺是否存在
        if(shop==null){
            stringRedisTemplate.opsForValue().set("null","",RedisConstants.CACHE_NULL_TTL,TimeUnit.MINUTES);
            return null;
        }

        //3.1添加到redis(Shop转String)
        String shopJson1 = JSONUtil.toJsonStr(shop);
        stringRedisTemplate.opsForValue().set(key,shopJson1,RedisConstants.CACHE_SHOP_TTL, TimeUnit.MINUTES);

        return shop;
    }*/










    /**
     * 更新商铺信息
     * @param shop
     * @return
     */
    @Transactional
    public Result update(Shop shop){
        Long id=shop.getId();
        String key=RedisConstants.CACHE_SHOP_KEY+id;

        if(id==null){
            return Result.fail("店铺id不能为空");
        }
        //1.更新数据库
        updateById(shop);
        //2.删除redis
        stringRedisTemplate.delete(key);

        return Result.ok();
    }

    @Override
    public Result queryShopByType(Integer typeId, Integer current, Double x, Double y) {
        // 1.判断是否需要根据坐标查询
        if (x == null || y == null) {
            // 不需要坐标查询，按数据库查询
            Page<Shop> page = query()
                    .eq("type_id", typeId)
                    .page(new Page<>(current, SystemConstants.DEFAULT_PAGE_SIZE));
            // 返回数据
            return Result.ok(page.getRecords());
        }

       int start= (current-1)*SystemConstants.DEFAULT_PAGE_SIZE;
        int end=current*SystemConstants.DEFAULT_PAGE_SIZE;

        //2.根据redis查询 GEO的店铺数据(5km以内)
        String key=RedisConstants.SHOP_GEO_KEY+typeId;
        GeoResults<RedisGeoCommands.GeoLocation<String>> records = stringRedisTemplate.opsForGeo()
                .search(key, 
                        GeoReference.fromCoordinate(x, y),
                        new Distance(5000),             // 半径 5km
                        RedisGeoCommands.GeoSearchCommandArgs.newGeoSearchArgs()
                                .includeDistance()        // 返回距离
                                .limit(end));                // 取前 end 条


        if(records==null){
            return Result.ok(Collections.emptyList());
        }


        List<GeoResult<RedisGeoCommands.GeoLocation<String>>> record = records.getContent();
        //本页起始下标已经超过实际查到的条数，说明没有下一页了，返回空集合
        if(record.size()<=start){
            return Result.ok(Collections.emptyList());
        }
        //4.截取start到end的数据
        List<Long> ids=new ArrayList<>(record.size());
        Map<String,Distance> distanceMap=new HashMap<>(record.size());
        record.stream().skip(start).forEach(
                singleRecord->{
                    ids.add(Long.valueOf(singleRecord.getContent().getName()));
                    distanceMap.put(singleRecord.getContent().getName(),singleRecord.getDistance());
                }

        );

        //5.根据id查询shop数据，并给每个shop的distance赋值
        String idStr = StringUtil.join(ids, ",");
        List<Shop> shops = query().in("id", ids).last("order by field ( id," + idStr + ")").list();
        for (Shop shop : shops) {
            shop.setDistance(distanceMap.get(shop.getId().toString()).getValue());
        }

        return Result.ok(shops);


    }


}

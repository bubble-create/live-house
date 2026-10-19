package com.hmdp.service.impl;

import cn.hutool.core.collection.CollectionUtil;
import cn.hutool.core.io.resource.StringResource;
import cn.hutool.core.util.StrUtil;
import cn.hutool.json.JSONUtil;
import com.hmdp.dto.Result;
import com.hmdp.entity.ShopType;
import com.hmdp.mapper.ShopTypeMapper;
import com.hmdp.service.IShopTypeService;
import com.baomidou.mybatisplus.extension.service.impl.ServiceImpl;
import com.hmdp.utils.RedisConstants;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Service;

import javax.annotation.Resource;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.stream.Collectors;

/**
 * <p>
 *  服务实现类
 * </p>
 *
 * @author Bu.
 * @since 2021-12-22
 */
@Service
public class ShopTypeServiceImpl extends ServiceImpl<ShopTypeMapper, ShopType> implements IShopTypeService {

    @Resource
    StringRedisTemplate stringRedisTemplate;


    /**
     * 缓存店铺分类  取出来的时候是String类型的list，呈现给前端的时候要转化为ShopType类型的list；
     * @return
     */
    @Override
    public Result queryTypeList() {

        String key=RedisConstants.CACHE_SHOP_TYPE_KEY;


        //1.根据id查询redis是否有相应缓存
        List<String> shopListJson = stringRedisTemplate.opsForList().range(key, 0, -1);
        //2.如果有，直接取出来
        if(CollectionUtil.isNotEmpty(shopListJson)){
            //记得加toString();****************
            List<ShopType> shopTypeList = JSONUtil.toList(shopListJson.toString(), ShopType.class);
            //排序
              Collections.sort(shopTypeList,(((o1, o2) -> o1.getSort() - o2.getSort())));
            return Result.ok(shopTypeList);
        }
        //3.没有就查询数据库（query()）
        List<ShopType> shopTypeList1 = query().orderByAsc("sort").list();


        //**************判断查询结果
        if (CollectionUtil.isEmpty(shopTypeList1)){
            return Result.fail("商铺类型不存在...");
        }

        //3.1并存入redis()
             //shopTypeList1先转成string类型的
        List<String> shopListJson2 = shopTypeList1.stream()
                .map(shopType -> JSONUtil.toJsonStr(shopType))
                .collect(Collectors.toList());
        stringRedisTemplate.opsForList().rightPushAll(key,shopListJson2);

        return Result.ok(shopTypeList1);
    }
}

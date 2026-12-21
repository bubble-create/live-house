package com.hmdp.service;

import com.hmdp.dto.Result;
import com.hmdp.entity.Shop;
import com.baomidou.mybatisplus.extension.service.IService;

/**
 * <p>
 *  服务类
 * </p>
 *
 * @author 小卜
 * @since 2026-12-22
 */
public interface IShopService extends IService<Shop> {

   public Result queryShopById(Long id);


   public Result update(Shop shop);


    public Result queryShopByType(Integer typeId, Integer current, Double x, Double y);
}

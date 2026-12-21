package com.hmdp.service;

import com.hmdp.dto.Result;
import com.hmdp.entity.VoucherOrder;
import com.baomidou.mybatisplus.extension.service.IService;

/**
 * <p>
 *  服务类
 * </p>
 *
 * @author 小卜
 * @since 2026-12-22
 */
public interface IVoucherOrderService extends IService<VoucherOrder> {

   public Result seckillVoucher(Long voucherId);

   public void handleVoucherOrder(VoucherOrder voucherOrder);

   public  void createVoucherOrder(VoucherOrder voucherOrder);
}

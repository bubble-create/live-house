package com.hmdp.service.impl;

import com.hmdp.config.RabbitMQConfig;
import com.hmdp.entity.VoucherOrder;
import com.hmdp.service.IVoucherOrderService;
import com.rabbitmq.client.Channel;
import lombok.extern.slf4j.Slf4j;
import org.springframework.amqp.rabbit.annotation.RabbitListener;
import org.springframework.amqp.support.AmqpHeaders;
import org.springframework.messaging.handler.annotation.Header;
import org.springframework.stereotype.Component;

import javax.annotation.Resource;
import java.io.IOException;

/**
 * ClassName: SeckillOrderConsumer
 * Description:
 *
 * @Author 小卜
 * @Create 2026/10/25 21:35
 * @Version 1.0
 */
@Slf4j
@Component
public class SeckillOrderConsumer {
    @Resource
private IVoucherOrderService voucherOrderService;

    @RabbitListener(queues = RabbitMQConfig.SECKILL_QUEUE)
    public void onSeckillOrder (VoucherOrder message,
                                Channel channel,
                                @Header(AmqpHeaders.DELIVERY_TAG) long deliveryTag) throws IOException {
        try {
         log.debug( "收到秒杀订单消息: {}" , message);
         // 1.处理订单：Redisson 锁 + DB 防重 + 扣库存 + 落库
         // 注意：消费者线程没有登录上下文，不能调 seckillVoucher（它依赖 UserHolder），必须走 handleVoucherOrder
         voucherOrderService.handleVoucherOrder(message);
         // 2.处理成功，确认消息（false：只确认当前这一条）
         channel.basicAck(deliveryTag, false );
        } catch (Exception e) {
    log.error( "处理秒杀订单失败, 消息转入死信队列, message: {}" , message, e);
         // 3.处理失败：不重回队列，直接进入死信队列
            channel.basicNack(deliveryTag, false , false );
        }

    }
}

package com.hmdp.config;

import com.hmdp.entity.VoucherOrder;
import com.hmdp.utils.RedisConstants;
import com.hmdp.utils.SeckillCorrelationData;
import lombok.extern.slf4j.Slf4j;
import org.springframework.amqp.core.*;
import org.springframework.amqp.rabbit.connection.ConnectionFactory;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.amqp.support.converter.Jackson2JsonMessageConverter;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.data.redis.core.StringRedisTemplate;

import javax.annotation.Resource;

/**
 * ClassName: RabbitMQConfig
 * Description:
 *
 * @Author 小卜
 * @Create 2026/10/23 11:11
 * @Version 1.0
 */
@Slf4j
@Configuration
public class RabbitMQConfig {

    @Resource
    private StringRedisTemplate stringRedisTemplate;

    // 队列名称
    public static final String SECKILL_QUEUE = "seckill.order.queue";
    // 交换机名称
    public static final String SECKILL_EXCHANGE = "seckill.order.exchange";
    // 路由Key
    public static final String SECKILL_KEY = "seckill.order.creat";


    /**
     * 死信交换机 / 队列：消费失败的消息进入这里，便于排查或定时补偿
     */
    public static final String SECKILL_DLX_EXCHANGE = "seckill.dlx.exchange";
    public static final String SECKILL_DLX_QUEUE = "seckill.dlx.queue";
    public static final String SECKILL_DLX_KEY = "seckill.dlx";


//分别指定死信和正常的队列和交换机          将正常队列和正常交换机绑定 √      将正常队列和死信交换机绑定 √     将死信交换机和死信队列绑定√

    /**
     * 1.业务交换机（direct：路由键精确匹配）
     */
    @Bean
    public DirectExchange seckillExchange() {
        return new DirectExchange(SECKILL_EXCHANGE);
    }

    /**
     * 2.业务队列：持久化 + 绑定死信交换机
     */
    @Bean
    public Queue seckillQueue() {
        return QueueBuilder.durable(SECKILL_QUEUE)
                .withArgument("x-dead-letter-exchange", SECKILL_DLX_EXCHANGE)
                .withArgument("x-dead-letter-routing-key", SECKILL_DLX_KEY)
                .build();
    }

    /**
     * 3.绑定：交换机 --(路由键)--> 队列
     */
    @Bean
    public Binding seckillBinding() {
        return BindingBuilder.bind(seckillQueue()).to(seckillExchange()).with(SECKILL_KEY);
    }

    /**
     * 4.死信交换机 + 死信队列 + 绑定
     */
    @Bean
    public DirectExchange seckillDlxExchange() {
        return new DirectExchange(SECKILL_DLX_EXCHANGE);
    }

    /**
     * 4.死信队列：持久化
     */
    @Bean
    public Queue seckillDlxQueue() {
        return QueueBuilder.durable(SECKILL_DLX_QUEUE).build();
    }

    @Bean
    public Binding seckillDlxBinding() {
        return BindingBuilder.bind(seckillDlxQueue()).to(seckillDlxExchange()).with(SECKILL_DLX_KEY);
    }


    /**
     * 5.消息转换器：JSON 序列化消息体
     */
    @Bean
    public Jackson2JsonMessageConverter messageConverter() {
        return new Jackson2JsonMessageConverter();
    }
    /**
     * 6.生产者确认：消息发出后 Broker 回调告知是否成功收到 / 路由
     */
    @Bean
    public RabbitTemplate rabbitTemplate(ConnectionFactory connectionFactory,
                                         Jackson2JsonMessageConverter converter) {
        RabbitTemplate template = new RabbitTemplate(connectionFactory);
        template.setMessageConverter(converter);
        template.setMandatory(true);
     
        // ack=false：消息没到达交换机（网络异常 / 交换机不存在）——异步确认失败，回滚预扣
        template.setConfirmCallback((correlationData, ack, cause) -> {
            if (!ack) {
                log.error("消息发送到交换机失败, cause: {}", cause);
                if (correlationData instanceof SeckillCorrelationData) {
                    SeckillCorrelationData data = (SeckillCorrelationData) correlationData;
                    rollbackSeckill(data.getVoucherId(), data.getUserId());
                }
            }
        });
        // 消息到达交换机、但没有匹配到任何队列时回调（Spring AMQP 2.2 API）
        template.setReturnCallback((message, replyCode, replyText, exchange, routingKey) -> {
            log.error("消息未路由到队列, exchange: {}, routingKey: {}, replyCode: {}, replyText: {}",
                    exchange, routingKey, replyCode, replyText);
                    //fromMessage：将消息体转换为 Java 对象，用于回滚预扣库存
            Object body = converter.fromMessage(message);
            if (body instanceof VoucherOrder) {
                VoucherOrder vo = (VoucherOrder) body;
                rollbackSeckill(vo.getVoucherId(), vo.getUserId());
            }
        });
        return template;
    }

    /**
     * 消息投递失败补偿：回滚 Redis 预扣库存 + 移除防重集合标记
     */
    private void rollbackSeckill(Long voucherId, Long userId) {
        stringRedisTemplate.opsForValue().increment(RedisConstants.SECKILL_STOCK_KEY + voucherId);
        stringRedisTemplate.opsForSet().remove(RedisConstants.SECKILL_ORDER_KEY + voucherId, userId.toString());
        log.error("秒杀消息投递失败，已回滚库存与防重标记, voucherId: {}, userId: {}", voucherId, userId);
    }

}

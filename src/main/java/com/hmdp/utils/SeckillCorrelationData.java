package com.hmdp.utils;

import org.springframework.amqp.rabbit.connection.CorrelationData;

/**
 * 秒杀消息的 CorrelationData：携带 voucherId / userId，
 * 供 confirm / return 回调在异步失败时精准回滚预扣的库存与防重标记。
 */
public class SeckillCorrelationData extends CorrelationData {

    private final Long voucherId;
    private final Long userId;

    public SeckillCorrelationData(Long orderId, Long voucherId, Long userId) {
        super(String.valueOf(orderId));
        this.voucherId = voucherId;
        this.userId = userId;
    }

    public Long getVoucherId() {
        return voucherId;
    }

    public Long getUserId() {
        return userId;
    }
}
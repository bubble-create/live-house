package com.hmdp.utils;

import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Component;

import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;

/**
 * ClassName: RedisIdWork
 * Description:
 *
 * @Author 小卜
 * @Create 2026/9/12 20:10
 * @Version 1.0
 */

@Component
public class RedisIdWork {

    StringRedisTemplate stringRedisTemplate;

    /**
     * 开始时间戳
     */
    private static final long BEGIN_TIMESTAMP = 1640995200L;

    public RedisIdWork (StringRedisTemplate stringRedisTemplate){
        this.stringRedisTemplate=stringRedisTemplate;
    }

    public long nextId(String keyPreFix) {
        //1.生成时间戳‘
        LocalDateTime date= LocalDateTime.now();
        long epochSecond = date.toEpochSecond(ZoneOffset.UTC);
        long timeStamp=epochSecond-BEGIN_TIMESTAMP;

        //2.生成序列号
        String format = date.format(DateTimeFormatter.ofPattern("yyyy-MM-dd"));
        long count=stringRedisTemplate.opsForValue().increment("icr:"+keyPreFix+format);

        //3.拼接
        return timeStamp<<32|count;

    }

}

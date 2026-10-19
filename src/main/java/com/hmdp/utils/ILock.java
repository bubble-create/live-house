package com.hmdp.utils;

import org.springframework.data.redis.core.StringRedisTemplate;

/**
 * ClassName: ILock
 * Description:
 *
 * @Author 小卜
 * @Create 2026/9/13 20:24
 * @Version 1.0
 */
public interface ILock {

   public boolean tryLock(long timeoutSec);


   public void unlock();





}

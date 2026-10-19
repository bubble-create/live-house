package com.hmdp.controller;

import com.hmdp.utils.RedisConstants;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import javax.annotation.Resource;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.TimeUnit;

/**
 * ClassName: TokenBatchController
 * Description:
 *
 * @Author 小卜
 * @Create 2026/9/21 17:16
 * @Version 1.0
 */
@RestController
@RequestMapping("/test")
public class TokenBatchController {

    @Resource
    private StringRedisTemplate stringRedisTemplate;

    /**
     * 批量生成 1000 个 token，并写入 Redis
     * 返回 token 列表
     */
    @GetMapping("/batchToken")
    public List<String> batchToken() {
        List<String> tokens = new ArrayList<>();

        for (int i = 1; i <= 1000; i++) {
            // 1. 模拟用户 id（1001 ~ 2000）
            Long userId = 1000L + i;

            // 2. 生成 token
            String token = UUID.randomUUID().toString().replace("-", "");

            // 3. 构造 hash 结构的用户信息（与 UserServiceImpl.login 保持一致）
            //    注意：id 必须存为 String，否则 BeanUtil.fillBeanWithMap 转 Long 会报错
            Map<String, String> userMap = new HashMap<>();
            userMap.put("id", userId.toString());
            userMap.put("nickName", "测试用户" + i);
            userMap.put("icon", "");

            // 4. 写入 Redis（key 规则和 hash 结构必须和登录逻辑完全一致）
            stringRedisTemplate.opsForHash().putAll(
                    RedisConstants.LOGIN_USER_KEY + token,
                    userMap
            );
            // 压测token有效期设为24小时，避免生成后未及时压测导致全部过期401
            stringRedisTemplate.expire(
                    RedisConstants.LOGIN_USER_KEY + token,
                    24, TimeUnit.HOURS
            );

            tokens.add(token);
        }

        return tokens;
    }
}
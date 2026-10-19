package com.hmdp.service.impl;

import cn.hutool.core.bean.BeanUtil;
import cn.hutool.core.bean.copier.CopyOptions;
import cn.hutool.core.lang.UUID;
import cn.hutool.core.util.RandomUtil;
import cn.hutool.core.util.StrUtil;
import com.baomidou.mybatisplus.extension.service.impl.ServiceImpl;
import com.hmdp.dto.LoginFormDTO;
import com.hmdp.dto.Result;
import com.hmdp.dto.UserDTO;
import com.hmdp.entity.User;
import com.hmdp.mapper.UserMapper;
import com.hmdp.service.IUserService;
import com.hmdp.utils.RedisConstants;
import com.hmdp.utils.RegexUtils;
import com.hmdp.utils.SystemConstants;
import com.hmdp.utils.UserHolder;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.BeanUtils;
import org.springframework.data.redis.connection.BitFieldSubCommands;
import org.springframework.data.redis.core.ListOperations;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Service;

import javax.annotation.Resource;
import javax.servlet.http.HttpServletRequest;
import javax.servlet.http.HttpSession;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;

/**
 * <p>
 * 服务实现类
 * </p>
 *
 * @author 虎哥
 * @since 2021-12-22
 */
@Service
@Slf4j
public class UserServiceImpl extends ServiceImpl<UserMapper, User> implements IUserService {

    @Resource
    StringRedisTemplate stringRedisTemplate;

    /**
     * 发送验证码
     * @param phone
     * @param session
     */
    @Override
    public Result sendCode(String phone, HttpSession session) {
        //1.校验手机号
        if(RegexUtils.isPhoneInvalid(phone)){
            return Result.fail("手机号格式错误");
        }
        //2.生成验证码
        String code = RandomUtil.randomNumbers(6);

        //3.发送验证码（模拟短信发送，打印到控制台）
        log.info("发送短信验证码成功，验证码:{}", code);

        //4.保存验证码到redis，并设置过期时间
        stringRedisTemplate.opsForValue().set(RedisConstants.LOGIN_CODE_KEY +phone,code,RedisConstants.LOGIN_CODE_TTL, TimeUnit.MINUTES);

        return Result.ok();

    }

    /**
     * 短信登录验证、注册
     * @param loginForm
     * @param session
     * @return
     */
    @Override
    public Result login(LoginFormDTO loginForm, HttpSession session) {
        //****************1.验证手机号
        String phone=loginForm.getPhone();
        if(RegexUtils.isPhoneInvalid(phone)){
            //直接Result返回
            return Result.fail("手机号格式错误");
        }

        //********************2.校验验证码  或者密码
        String cacheCode = stringRedisTemplate.opsForValue().get(RedisConstants.LOGIN_CODE_KEY+phone);
        String code=loginForm.getCode();
        if(cacheCode == null || !cacheCode.equals(code)){
            return Result.fail("验证码错误");
        }


        //2.查询用户
        User user = query().eq("phone", loginForm.getPhone()).one();
        if(user==null){
            //创建
            user=createUser(loginForm);

        }
        //3.保存用户到redis
             // (用token登陆令牌)(存)
        String token = UUID.randomUUID().toString();
            //(user对象用hash存储)
        UserDTO userDTO= BeanUtil.copyProperties(user,UserDTO.class);
        //StringRedisTemplate要求hash的value必须是String，将所有字段值转为字符串（id是Long）
        Map<String, Object> userMap = BeanUtil.beanToMap(userDTO, new java.util.HashMap<>(),
                CopyOptions.create()
                        .setIgnoreNullValue(true)
                        .setFieldValueEditor((fieldName, fieldValue) -> fieldValue.toString()));

            //存入redis()
        stringRedisTemplate.opsForHash().putAll(RedisConstants.LOGIN_USER_KEY+token,userMap);

        //***********************设置有效期************************
        stringRedisTemplate.expire(RedisConstants.LOGIN_USER_KEY+token,30L,TimeUnit.MINUTES);

        //4.返回token
        return Result.ok(token);

    }

    @Override
    public Result logout(HttpServletRequest request) {

        // 1. 从请求头里取出 token
        String token = request.getHeader("authorization");
        if (StrUtil.isBlank(token)) {
            return Result.ok();  // 没带 token，本来就没登录，直接返回成功
        }

        // 2. 拼出 Redis 的 key
        String key = RedisConstants.LOGIN_USER_KEY + token;

        // 3. 删除 Redis 里的用户信息
        stringRedisTemplate.delete(key);

        return Result.ok();
    }

    @Override
    public Result sign() {
        //1.构建redis的key
        Long userId = UserHolder.getUser().getId();
        LocalDate now = LocalDate.now();
        String keyPreFix = now.format(DateTimeFormatter.ofPattern(":yyyyMM"));
        String key=RedisConstants.USER_SIGN_KEY+userId+keyPreFix;

        //2.存入redis
        stringRedisTemplate.opsForValue().setBit(key,now.getDayOfMonth()-1,true);
        return Result.ok();

    }

    /**
     * 连续签到
     * @return
     */
    @Override
    public Result signCount() {
        //1.用field取出签到数据
          //11.构建redis的key
        Long userId = UserHolder.getUser().getId();
        LocalDate now = LocalDate.now();
        String keyPreFix = now.format(DateTimeFormatter.ofPattern(":yyyyMM"));
        String key=RedisConstants.USER_SIGN_KEY+userId+keyPreFix;
        int dayOfMonth = now.getDayOfMonth();
        //dayOfMonth：要读的位数。     .valueAt(0):表示从第 0 位开始读。
        List<Long> list = stringRedisTemplate.opsForValue().bitField(key, BitFieldSubCommands.create().get(BitFieldSubCommands.BitFieldType.unsigned(dayOfMonth)).valueAt(0));

        if(list==null||list.isEmpty()){
            return Result.ok(0);
        }
        Long num = list.get(0);
        if( num==null||num==0 ){
            return Result.ok(0);
        }

        int count=0;
        while(true){
            long l = num & 1;
            if(l==1){
                count++;
                num = num >>> 1;
            }else{
                break;
            }
        }

            return Result.ok(count);
    }
    public User createUser(LoginFormDTO loginForm){
        User user=new User();
        user.setCreateTime(LocalDateTime.now());
        user.setPhone(loginForm.getPhone());
        user.setNickName(SystemConstants.USER_NICK_NAME_PREFIX+RandomUtil.randomString(10));
        save(user);
        return user;
    }
}

package com.hmdp.service.impl;

import cn.hutool.core.bean.BeanUtil;
import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import com.fasterxml.jackson.databind.exc.InvalidFormatException;
import com.hmdp.dto.Result;
import com.hmdp.dto.UserDTO;
import com.hmdp.entity.Follow;
import com.hmdp.entity.User;
import com.hmdp.mapper.FollowMapper;
import com.hmdp.service.IFollowService;
import com.baomidou.mybatisplus.extension.service.impl.ServiceImpl;
import com.hmdp.service.IUserService;
import com.hmdp.utils.RedisConstants;
import com.hmdp.utils.UserHolder;
import org.springframework.data.redis.core.RedisTemplate;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Service;

import javax.annotation.Resource;
import java.util.Collections;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * <p>
 *  服务实现类
 * </p>
 *
 * @author 小卜
 * @since 2026-12-22
 */
@Service
public class FollowServiceImpl extends ServiceImpl<FollowMapper, Follow> implements IFollowService {


    @Resource
    StringRedisTemplate stringRedisTemplate;

    @Resource
    IUserService userService;

    /**
     * 判断用户是否已关注当前传入的id，并赋值给相关字段
     * @param id
     * @return
     */
    @Override
    public Result isFollow(Long id) {
        Long userId = UserHolder.getUser().getId();
        //查数据库有没有这条数据
        /*Integer count = query().eq("user_id", userId).eq("follow_user_id", id).count();
        return Result.ok(count>0);*/

        //在redis中查找(id为被关注的用户id)-----------这种逻辑，set不存在和set不存在但DB中存在，都会返回false，数据一致性不好

       /* String key=RedisConstants.USER_FOLLOW_KEY+userId;
        Boolean member = stringRedisTemplate.opsForSet().isMember(key, userId);
        return Result.ok(member);*/

        //用缓存穿透

        String key = RedisConstants.USER_FOLLOW_KEY + userId;
        // 1. 先查 Redis（命中直接返回，加速）
        Boolean member = stringRedisTemplate.opsForSet().isMember(key, id.toString());
        // Redis 里明确有没有，有直接返回
        if (member != null) {
            return Result.ok(member);
        }
            // 2. Redis 没数据（key 不存在或被清），回源查 DB
            Integer count = query()
                    .eq("user_id", userId)
                    .eq("follow_user_id", id)
                    .count();
            boolean isFollowed = count > 0; // 3. 回写 Redis（避免下次再打 DB）
            if (isFollowed) {
                /**
                 * id.toString()：id 是 null 时直接抛 NPE。
                 * String.valueOf(id)：内部做了 null 判断，返回 "null" 字符串，不会抛异常。
                 */
                stringRedisTemplate.opsForSet().add(key, id.toString());
            }
            // 注意：如果未关注，不写入空值，否则 Set 会越来越大； // 也可以写入空标记（用单独的 key 标记"未关注"）防止缓存穿透 return Result.ok(isFollowed);

        return Result.ok(isFollowed);
    }

    @Override
    public Result follow(Long id, Boolean isFollow) {

        Long userId = UserHolder.getUser().getId();
        String key=RedisConstants.USER_FOLLOW_KEY+userId;
        if(isFollow==Boolean.TRUE){


                //没关注 添加
                Follow follow=new Follow()
                        .setFollowUserId(id)
                        .setUserId(userId);
                boolean isSave = save(follow);
                if(isSave){
                    stringRedisTemplate.opsForSet().add(key,String.valueOf(id));
                }



        }else{
            boolean isRemove = remove(new QueryWrapper<Follow>().eq("user_id", userId).eq("follow_user_id", id));
            if(isRemove) {
                //如果从数据库中删除成功，那就在redis中删除
                stringRedisTemplate.opsForSet().remove(key, id);
            }

        }
        return Result.ok();

    }

    @Override
    public Result followCommons(Long id) {
        Long userId=UserHolder.getUser().getId();
        String key1=RedisConstants.USER_FOLLOW_KEY+userId;
        String key2=RedisConstants.USER_FOLLOW_KEY+id;
        Set<String> intersect = stringRedisTemplate.opsForSet().intersect(key1, key2);
        if(!intersect.isEmpty()){
            //如果不为空，根据这些id查询信息赋值为DTO
            List<Long> ids = intersect.stream().map(Long::valueOf).collect(Collectors.toList());
            List<UserDTO> users = userService.listByIds(ids).stream()
                    .map(user -> BeanUtil.copyProperties(user,UserDTO.class)).collect(Collectors.toList());
            return Result.ok(users);

        }
            return Result.ok(Collections.emptyList());


    }
}

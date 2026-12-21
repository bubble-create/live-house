package com.hmdp.service.impl;

import cn.hutool.core.bean.BeanUtil;

import cn.hutool.core.util.StrUtil;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.hmdp.dto.Result;
import com.hmdp.dto.ScrollResult;
import com.hmdp.dto.UserDTO;
import com.hmdp.entity.Blog;
import com.hmdp.entity.Follow;
import com.hmdp.entity.User;
import com.hmdp.mapper.BlogMapper;
import com.hmdp.service.IBlogService;
import com.baomidou.mybatisplus.extension.service.impl.ServiceImpl;
import com.hmdp.service.IFollowService;
import com.hmdp.service.IUserService;
import com.hmdp.utils.RedisConstants;
import com.hmdp.utils.SystemConstants;
/*import com.sun.org.apache.xpath.internal.operations.Bool;*/
import com.hmdp.utils.UserHolder;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ZSetOperations;
import org.springframework.stereotype.Service;

import javax.annotation.Resource;
import java.util.ArrayList;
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
public class BlogServiceImpl extends ServiceImpl<BlogMapper, Blog> implements IBlogService {
    @Resource
    private IBlogService blogService;
    @Resource
    private IUserService userService;

    @Resource
    private IFollowService followService;

    @Resource
    private StringRedisTemplate stringRedisTemplate;

    @Override
    public List<Blog> queryHotBlog(Integer current) {
        // 根据用户查询
        Page<Blog> page = blogService.query()
                .orderByDesc("liked")
                .page(new Page<>(current, SystemConstants.MAX_PAGE_SIZE));
        // 获取当前页数据
        List<Blog> records = page.getRecords();
        // 查询用户
        records.forEach(blog -> {
            this.isLike(blog);
            this.queryBlogUser(blog);
        });

        return records;


    }

    private void queryBlogUser(Blog blog) {
        Long userId = blog.getUserId();
        User user = userService.getById(userId);
        blog.setName(user.getNickName());
        blog.setIcon(user.getIcon());
    }

    @Override
    public Blog queryBlog(long id) {
        //1.查询blog
        Blog blog = getById(id);
        //2.查询blog有关的用户
        queryBlogUser(blog);
        isLike(blog);
        return blog;
    }

    @Override
    public Result likeBlog(Long id) {

        Long userId = UserHolder.getUser().getId();
        String key= RedisConstants.BLOG_LIKED_KEY +id;
        //1判断是否点赞
        Double score = stringRedisTemplate.opsForZSet().score(key, String.valueOf(userId));

        if(score!=null){
            //1.1.如果已经点赞，点赞数减一and取消redis集合中的用户id
            boolean isSuccess = update().setSql("liked = liked - 1").eq("id", id).update();
            if(isSuccess) {
                stringRedisTemplate.opsForZSet().remove(key, String.valueOf(userId));
            }
        }else{
            //1.2 如果没有点赞，点赞数加一and添加redis集合中的用户id
            boolean isSuccess = update().setSql("liked=liked+1").eq("id", id).update();
            if(isSuccess) {
                stringRedisTemplate.opsForZSet().add(key, String.valueOf(userId),System.currentTimeMillis());
            }
        }
        return Result.ok();

    }

    /**
     * 点赞排行榜，前5
     * @param id
     * @return
     */
    @Override
    public Result blogLikes(Long id) {
        String key = RedisConstants.BLOG_LIKED_KEY + id;
        // 1.查询top5的点赞用户 zrange key 0 4
        Set<String> top5 = stringRedisTemplate.opsForZSet().range(key, 0, 4);
        if (top5 == null || top5.isEmpty()) {
            return Result.ok(Collections.emptyList());
        }
        // 2.解析出其中的用户id
        List<Long> ids = top5.stream().map(Long::valueOf).collect(Collectors.toList());
        String idStr = StrUtil.join(",", ids);
        // 3.根据用户id查询用户 WHERE id IN ( 5 , 1 ) ORDER BY FIELD(id, 5, 1)
        List<UserDTO> userDTOS = userService.query()
                .in("id", ids).last("ORDER BY FIELD(id," + idStr + ")").list()
                .stream()
                .map(user -> BeanUtil.copyProperties(user, UserDTO.class))
                .collect(Collectors.toList());
        // 4.返回
        return Result.ok(userDTOS);
    }

    @Override
    public Result saveBlog(Blog blog) {
        //1. 获取登录用户
        UserDTO user = UserHolder.getUser();

        blog.setUserId(user.getId());

        //2. 保存探店博文
        blogService.save(blog);

        //3存的key后面加的应该是该作者粉丝的id
           //3.1根据userId查询redis（如果没有在查询数据库）（缓存穿透）
        List<Follow> follows = followService.query().eq("follow_user_id", user.getId()).list();
        List<Long> fanIds=new ArrayList<>();
        for (Follow follow : follows) {
            fanIds.add(follow.getUserId());
        }

        for (Long fanId : fanIds) {
            String key=RedisConstants.USER_FEED_KEY+fanId;
            //3.2存入redis
            stringRedisTemplate.opsForZSet().add(key,blog.getId().toString(),System.currentTimeMillis());
        }

        //4. 返回id
        return Result.ok(blog.getId());
    }

    @Override
    public Result pushToFollwer(Long lastId, Long offset) {
        Long userId = UserHolder.getUser().getId();
        String key=RedisConstants.USER_FEED_KEY+userId;
        //1.倒序从redis中取出value（blogId）
        Set<ZSetOperations.TypedTuple<String>> typedTuples = stringRedisTemplate.opsForZSet().reverseRangeByScoreWithScores(key, 0, lastId, offset, 2);
        //2.非空判断
        if(typedTuples==null||typedTuples.isEmpty()){
            return Result.ok(Collections.emptyList());
        }

        //3.遍历set集合取出value（blogId）和score   提取blogId的list    并且更新offset和minTime（上一次分页查询最小的lastId）
        List<Long> ids=new ArrayList<>(typedTuples.size());
              //typedTuples：5 4 4 3 3 2 1
        int os=1;
        long minTime=0;
        for (ZSetOperations.TypedTuple<String> typedTuple : typedTuples) {
                ids.add(Long.valueOf(typedTuple.getValue()));
                long time=typedTuple.getScore().longValue();
                if (time!=minTime){
                    minTime=time;
                    //
                    os=1;
                }else{//minTime==time
                    os++;

                }
        }
        //3.根据ids查找blogs
        //List<Blog> blogs = blogService.listByIds(ids);//这样写无法保证顺序   typedTuples是按照这个顺序呈现的，但是直接listByIds就打乱了顺序，无法让最新的博客在最前面
        String idStr =StrUtil.join(",",ids);
        List<Blog> blogs = blogService.query().in("id", ids).last("order by field (id," + idStr + ")").list();
        for (Blog blog : blogs) {
            queryBlogUser(blog);
            isLike(blog);
        }

        ScrollResult r=new ScrollResult();
        r.setList(blogs);
        r.setOffset(os);
        r.setMinTime(minTime);

        return Result.ok(r);

    }

    /**
     * 根据传入的blogId判断用户是否点赞，赋值给isLike字段
     * @param blog
     * @return
     */
    public void isLike(Blog blog){
        String key=RedisConstants.BLOG_LIKED_KEY+blog.getId();
        UserDTO user = UserHolder.getUser();
        if(user==null){
            //hot路径不需要登陆就能查看，恰好hot内部用到了isLike()方法，没有token，userId就是null
            //如果null，直接就返回，相当于不执行这个方法，因为hot界面前端不需要isLike字段。
            return;
        }
        Long userId=user.getId();
        Double score = stringRedisTemplate.opsForZSet().score(key, String.valueOf(userId));
        //
        blog.setIsLike(score!=null);
        
    }
}

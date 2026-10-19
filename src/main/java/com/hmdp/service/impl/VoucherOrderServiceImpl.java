package com.hmdp.service.impl;

import ch.qos.logback.core.util.TimeUtil;
import cn.hutool.core.bean.BeanUtil;
import cn.hutool.db.nosql.redis.RedisDS;
import cn.hutool.json.JSONUtil;
import com.hmdp.dto.Result;
import com.hmdp.entity.SeckillVoucher;
import com.hmdp.entity.VoucherOrder;
import com.hmdp.mapper.VoucherOrderMapper;
import com.hmdp.service.ISeckillVoucherService;
import com.hmdp.service.IVoucherOrderService;
import com.baomidou.mybatisplus.extension.service.impl.ServiceImpl;
import com.hmdp.utils.RedisIdWork;
import com.hmdp.utils.SimpleRedisLock;
import com.hmdp.utils.UserHolder;
import lombok.extern.slf4j.Slf4j;
import org.redisson.api.RLock;
import org.redisson.api.RedissonClient;
import org.springframework.aop.framework.AopContext;
import org.springframework.core.io.ClassPathResource;
import org.springframework.data.redis.connection.stream.*;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import javax.annotation.PostConstruct;
import javax.annotation.Resource;
import java.time.Duration;
import java.time.LocalDateTime;
import java.util.Collection;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.concurrent.*;
import java.util.concurrent.locks.Lock;

/**
 * <p>
 *  服务实现类
 * </p>
 *
 * @author 虎哥
 * @since 2021-12-22
 */
@Slf4j
@Service
public class VoucherOrderServiceImpl extends ServiceImpl<VoucherOrderMapper, VoucherOrder> implements IVoucherOrderService {

    @Resource
    private ISeckillVoucherService seckillVoucherService;

    @Resource
    private RedisIdWork redisIdWork;

    @Resource
    StringRedisTemplate stringRedisTemplate;

    @Resource
    RedissonClient redissonClient;

    //提前获取代理对象
    IVoucherOrderService proxy;


    private static final DefaultRedisScript<Long> UNLOCK_SCRIPT;

    static {
        UNLOCK_SCRIPT = new DefaultRedisScript<>();
        UNLOCK_SCRIPT.setLocation(new ClassPathResource("seckill.lua"));
        UNLOCK_SCRIPT.setResultType(Long.class);
    }

 /*   //阻塞队列
    private BlockingQueue<VoucherOrder> orderTasks = new ArrayBlockingQueue<>(1024 * 1024);*/
    //线程池
    private static final ExecutorService SECKILL_ORDER_EXECUTOR = Executors.newSingleThreadExecutor();

    @PostConstruct
    private void init() {
        SECKILL_ORDER_EXECUTOR.submit(new VoucherOrderHandler());
    }

    //线程任务
    private class VoucherOrderHandler implements Runnable {

        @Override
        public void run() {
            String quenueName="stream.orders";
            while (true) {
                try {

                    //1.读取消息队列 XREADGROUP GROUP g1 c1 COUNT 1  STREAMS stream.orders >(>代表读取下一个未消费的信息)
                         //Empty代表没有阻塞   如果Stream没有新消息，就立刻返回空列表
                    List<MapRecord<String, Object, Object>> result = stringRedisTemplate.opsForStream().read(
                            Consumer.from("g1", "c1"),
                            StreamReadOptions.empty().count(1),
                            //lastConsumed代表> 读取下一个未消费的信息
                            StreamOffset.create(quenueName, ReadOffset.lastConsumed()));
                    //2.判断是否有信息

                    if(result==null||result.isEmpty()){
                        //2.2没有就countinue 执行下一次循环
                        continue;
                    }
                       //2.1有就提交
                    MapRecord<String, Object, Object> record = result.get(0);
                    Map<Object, Object> map = record.getValue();
                    VoucherOrder voucherOrder = BeanUtil.fillBeanWithMap(map, new VoucherOrder(), true);

                    //上传订单后ack确认
                    handleVoucherOrder(voucherOrder);

                    //3.确认ACK消息 XACK stream.orders g1 id
                    stringRedisTemplate.opsForStream().acknowledge(quenueName,"g1",record.getId());
                    //3.1如果确认失败就报错 执行penidnglist操作


                } catch (Exception e) {
                    //捕获 Exception，记日志，别抛出。这样单个订单处理失败，不会影响后续订单。
                    log.error("处理订单异常", e);
                    handlePendingList();
                }
            }
        }

        private void handlePendingList(){
            try {
                while (true) {
                    //1.读取PENDINGLIST XREADGROUP GROUP g1 c1 COUNT 1 BLOCK 2000 STREAMS stream.orders 0
                    //Empty代表没有阻塞   如果Stream没有新消息，就立刻返回空列表
                    String quenueName = "stream.orders";
                    List<MapRecord<String, Object, Object>> result = stringRedisTemplate.opsForStream().read(
                            Consumer.from("g1", "c1"),
                            StreamReadOptions.empty().count(1).block(Duration.ofSeconds(2)),
                            //lastConsumed代表> 读取下一个未消费的信息
                            StreamOffset.create(quenueName, ReadOffset.from("0")));
                    //2.判断是否有信息

                    if (result == null || result.isEmpty()) {
                        //2.2读到空就break，结束循环，执行上面的主循环，读取新的消息
                       break;
                    }
                    //2.1有就提交
                    MapRecord<String, Object, Object> record = result.get(0);
                    Map<Object, Object> map = record.getValue();
                    VoucherOrder voucherOrder = BeanUtil.fillBeanWithMap(map, new VoucherOrder(), true);
                    handleVoucherOrder(voucherOrder);


                    //3.确认ACK消息 XACK stream.orders g1 id
                    stringRedisTemplate.opsForStream().acknowledge(quenueName, "g1", record.getId());
                    //3.1如果确认失败就报错

                }
            } catch (Exception e) {
                //打印错误信息即可，不需要递归，因为一旦上面try的代码块抛了异常，就会打印错误信息再次执行循环，直到pendinglist为空
                log.error("处理pending订单异常",e);
                try {
                    Thread.sleep(20);
                } catch (InterruptedException ex) {
                    e.printStackTrace();
                }
            }
        }




     /*   @Override
        public void run() {
            while (true) {
                try {
                    //从队列取出voucherOrder
                    VoucherOrder voucherOrder = orderTasks.take();
                    //
                    handleVoucherOrder(voucherOrder);

                } catch (InterruptedException e) {
                    //捕获 Exception，记日志，别抛出。这样单个订单处理失败，不会影响后续订单。
                    log.error("处理订单异常", e);
                }
            }
        }*/
    }


    @Override
    public Result seckillVoucher(Long voucherId) {
        Long id = UserHolder.getUser().getId();
        long orderId = redisIdWork.nextId("order");
        //1.执行lua脚本
        Long result = stringRedisTemplate.execute(
                UNLOCK_SCRIPT,
                Collections.emptyList(),
                voucherId.toString(), id.toString(),String.valueOf(orderId)
        );
        //2.判断是否为0
        if (result.intValue() != 0) {
            //2.2 不为零，没有购买资格
            return Result.fail(result.intValue() == 1 ? "库存不足" : "不能重复下单");
        }


      /*  VoucherOrder voucherOrder = new VoucherOrder()
                .setVoucherId(voucherId)
                .setUserId(userId)
                .setId(orderId);
        orderTasks.add(voucherOrder);
        */

//强转获取代理对象
        proxy = (IVoucherOrderService) AopContext.currentProxy();

        //3.返回订单id
        return Result.ok(orderId);
    }

    public void handleVoucherOrder(VoucherOrder voucherOrder) {
        Long userId = voucherOrder.getUserId();
        //用redisson分布式锁，万一redis数据和数据库数据不一致
        RLock lock = redissonClient.getLock("lock:order:" + userId.toString());
        boolean success = lock.tryLock();
        if (!success ) {
            log.error("不允许重复下单");
            return;
        }
        try {
            proxy.createVoucherOrder(voucherOrder);
        } finally {
            //一定要释放锁
            lock.unlock();
        }
    }


    @Transactional
    public void createVoucherOrder(VoucherOrder voucherOrder) {
        Long userId = voucherOrder.getUserId();

        //**********************查询这个用户之前是否买过一次
        int count = query().eq("user_id", userId).eq("voucher_id", voucherOrder.getVoucherId()).count();

        if (count > 0) {
            log.error("不可重复购买");
            return;
        }

        //4.有库存就扣减库存。创建订单  返回订单id*********************
        boolean success = seckillVoucherService.update()
                .setSql("stock=stock-1")
                .eq("voucher_id", voucherOrder.getVoucherId())
                //再次判断库存是否大于零
                .gt("stock", 0)
                .update();

       /* long orderId = redisIdWork.nextId("order");*/

       /*     //5.将订单信息插入订单表
            VoucherOrder voucherOrder = new VoucherOrder()
                    .setVoucherId(voucherId)
                    .setUserId(userId)
                    .setId(orderId);*/
        //创建订单
        save(voucherOrder);


    }



     /*public Result seckillVoucher(Long voucherId) {


        //1.检查优惠卷时间****************************
        SeckillVoucher voucher = seckillVoucherService.getById(voucherId);
        //2.过期返回错误信息
        if(voucher.getBeginTime().isAfter(LocalDateTime.now())){
            return Result.fail("秒杀尚未开始");
        }
        if(voucher.getEndTime().isBefore(LocalDateTime.now())){
            return Result.fail("秒杀已结束");
        }
        //3.未过期检查库存
        if(voucher.getStock()<=0){
            return Result.fail("库存不足");
        }


        Long userId = UserHolder.getUser().getId();


       // SimpleRedisLock simpleRedisLock=new SimpleRedisLock("order"+userId,stringRedisTemplate);

        RLock lock = redissonClient.getLock("lock_order:" + userId);

        //上锁(无参失败不等待)
        boolean success = lock.tryLock();

        //上锁失败就返回错误信息
        if(!success){
            return Result.fail("不允许重复下单");
        }

        //上锁成功执行业务
        try {
            //获取代理对象(事务)
            IVoucherOrderService proxy = (IVoucherOrderService) AopContext.currentProxy();
            return proxy.createVoucherOrder(voucherId);
        } finally {
            //释放锁
            lock.unlock();
        }

    }
*/
}

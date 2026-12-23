package com.itops.ticket.cache;

import com.itops.ticket.dto.TicketDetailVO;

import java.util.Collection;
import java.util.function.Supplier;

/**
 * 工单详情缓存抽象。实现类：RedisTicketCache（生产/联调）、NoOpTicketCache（测试）。
 */
public interface TicketCache {

    /** 布隆过滤器预判：返回 false 表示工单一定不存在，可直接 404（防穿透第一道） */
    boolean mightExist(Long ticketId);

    /** 读缓存：null=未命中，"__NULL__"=空值缓存命中，其他为详情 JSON */
    String getRaw(Long ticketId);

    /** 反序列化缓存值；空值标记直接抛 404 业务异常；JSON 损坏返回 null（按未命中处理） */
    TicketDetailVO decode(String raw);

    /** 写入详情缓存，TTL 随机 30±5 分钟（防雪崩） */
    void put(Long ticketId, TicketDetailVO detail);

    /** 写入空值缓存（短 TTL 2 分钟，防穿透第二道） */
    void putNull(Long ticketId);

    /** 删除缓存（Cache Aside：DB 更新成功后调用） */
    void evict(Long ticketId);

    /** 新建工单后加入布隆过滤器 */
    void addToBloom(Long ticketId);

    /** 启动时用 DB 全量工单 id 初始化布隆过滤器 */
    void initBloom(Collection<Long> existingIds);

    /** 持有重建互斥锁执行 loader，锁内做二次检查，保证热点 key 过期时只有一个线程回源 DB */
    <T> T rebuildWithLock(Long ticketId, Supplier<T> loader);
}

package com.itops.ticket.cache;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.itops.ticket.entity.Ticket;
import com.itops.ticket.mapper.TicketMapper;
import com.itops.ticket.service.TicketService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.stereotype.Component;

import java.util.List;

/**
 * 启动时：① 用 DB 现有工单 id 初始化布隆过滤器；② 预热「待处理 + 高优先级」热点工单详情缓存。
 * 任何异常只告警不阻断启动（例如 Redis 暂时不可用）。
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class TicketCacheInitializer implements ApplicationRunner {

    private static final int HOT_TICKET_LIMIT = 50;

    private final TicketCache ticketCache;
    private final TicketMapper ticketMapper;
    private final TicketService ticketService;

    @Override
    public void run(ApplicationArguments args) {
        try {
            List<Long> ids = ticketMapper.selectList(new LambdaQueryWrapper<Ticket>().select(Ticket::getId))
                    .stream()
                    .map(Ticket::getId)
                    .toList();
            ticketCache.initBloom(ids);
            int warmed = ticketService.warmUpHotTickets(HOT_TICKET_LIMIT);
            log.info("缓存初始化完成：布隆过滤器载入 {} 个工单 id，预热热点工单 {} 条", ids.size(), warmed);
        } catch (Exception e) {
            log.warn("缓存初始化失败（不影响服务启动）: {}", e.getMessage());
        }
    }
}

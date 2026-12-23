package com.itops.ticket.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.itops.ticket.ai.AgentClient;
import com.itops.ticket.cache.TicketCache;
import com.itops.ticket.entity.Ticket;
import com.itops.ticket.entity.TicketComment;
import com.itops.ticket.enums.TicketStatus;
import com.itops.ticket.mapper.TicketCommentMapper;
import com.itops.ticket.mapper.TicketMapper;
import com.itops.ticket.security.LoginUser;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 工单 AI 面板：处理建议、相似工单、摘要、回复草稿；已解决工单沉淀到向量库供相似检索。
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class TicketAiService {

    private final TicketService ticketService;
    private final TicketMapper ticketMapper;
    private final TicketCommentMapper commentMapper;
    private final TicketCache ticketCache;
    private final AgentClient agentClient;

    public Map<String, Object> suggestion(Long ticketId, LoginUser operator) {
        Ticket ticket = ticketService.requireVisibleTicket(ticketId, operator);
        return agentClient.suggestion(ticket.getTitle(), ticket.getDescription(), ticket.getCategory());
    }

    public List<Map<String, Object>> similar(Long ticketId, LoginUser operator) {
        Ticket ticket = ticketService.requireVisibleTicket(ticketId, operator);
        return agentClient.similarTickets(ticket.getTitle(), ticket.getDescription(), 5);
    }

    /** 生成 3 行以内摘要并回写 ticket.ai_summary（同时失效详情缓存） */
    public Map<String, Object> summary(Long ticketId, LoginUser operator) {
        Ticket ticket = ticketService.requireVisibleTicket(ticketId, operator);
        Map<String, Object> result = agentClient.summarize(ticket.getTitle(), ticket.getDescription());
        Object summaryObj = result.get("summary");
        String summary = summaryObj == null ? null : String.valueOf(summaryObj).trim();
        if (StringUtils.hasText(summary)) {
            String stored = summary.length() > 480 ? summary.substring(0, 480) : summary;
            ticketMapper.update(null, new LambdaUpdateWrapper<Ticket>()
                    .eq(Ticket::getId, ticketId)
                    .set(Ticket::getAiSummary, stored));
            ticketCache.evict(ticketId);
            result.put("summary", stored);
        }
        return result;
    }

    /** 回复草稿：把工单描述与最近 5 条公开回复作为上下文交给 Agent 生成话术 */
    public Map<String, Object> replyDraft(Long ticketId, LoginUser operator) {
        Ticket ticket = ticketService.requireVisibleTicket(ticketId, operator);
        List<TicketComment> recent = commentMapper.selectList(new LambdaQueryWrapper<TicketComment>()
                .eq(TicketComment::getTicketId, ticketId)
                .eq(TicketComment::getInternal, 0)
                .orderByDesc(TicketComment::getId)
                .last("LIMIT 5"));
        Collections.reverse(recent);
        StringBuilder conversation = new StringBuilder();
        for (TicketComment c : recent) {
            conversation.append(c.getUserId() != null && c.getUserId().equals(operator.getId()) ? "工程师" : "用户")
                    .append("：").append(c.getContent()).append("\n");
        }
        return agentClient.replyDraft(ticket.getTitle(), ticket.getDescription(), ticket.getCategory(), conversation.toString());
    }

    /** 已解决工单写入向量库（失败只记日志，不影响解决主流程） */
    public void indexSolvedTicket(Long ticketId) {
        try {
            Ticket ticket = ticketMapper.selectById(ticketId);
            if (ticket == null) {
                return;
            }
            String content = "标题：" + ticket.getTitle() + "\n描述：" + ticket.getDescription()
                    + (StringUtils.hasText(ticket.getCategory()) ? "\n分类：" + ticket.getCategory() : "");
            agentClient.indexTicket(ticketId, ticket.getTitle(), content);
        } catch (Exception e) {
            log.warn("已解决工单写入向量库失败（不影响主流程）: ticketId={}, reason={}", ticketId, e.getMessage());
        }
    }

    /** 批量把存量已解决/已关闭工单写入向量库（演示/初始化用） */
    public int reindexSolvedTickets() {
        List<Ticket> solved = ticketMapper.selectList(new LambdaQueryWrapper<Ticket>()
                .in(Ticket::getStatus, TicketStatus.RESOLVED.getCode(), TicketStatus.CLOSED.getCode())
                .orderByDesc(Ticket::getCreateTime)
                .last("LIMIT 500"));
        int indexed = 0;
        for (Ticket ticket : solved) {
            try {
                String content = "标题：" + ticket.getTitle() + "\n描述：" + ticket.getDescription()
                        + (StringUtils.hasText(ticket.getCategory()) ? "\n分类：" + ticket.getCategory() : "");
                agentClient.indexTicket(ticket.getId(), ticket.getTitle(), content);
                indexed++;
            } catch (Exception e) {
                log.warn("批量索引工单失败: ticketId={}, reason={}", ticket.getId(), e.getMessage());
            }
        }
        return indexed;
    }

    /** 检索测试/调试用：把工单文本交给 Agent 检索知识库 */
    public List<Map<String, Object>> searchKnowledge(String question, int topK) {
        return new ArrayList<>(agentClient.kbSearch(question, topK));
    }

    /** 统计用：返回 {ticketId, title, category} 列表（预留） */
    public Map<String, Object> brief(Ticket ticket) {
        Map<String, Object> map = new LinkedHashMap<>();
        map.put("ticketId", ticket.getId());
        map.put("title", ticket.getTitle());
        map.put("category", ticket.getCategory());
        return map;
    }
}

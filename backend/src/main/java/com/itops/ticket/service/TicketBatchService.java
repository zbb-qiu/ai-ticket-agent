package com.itops.ticket.service;

import com.itops.ticket.common.BusinessException;
import com.itops.ticket.common.ResultCode;
import com.itops.ticket.dto.TicketBatchDtos;
import com.itops.ticket.dto.TicketDetailVO;
import com.itops.ticket.security.LoginUser;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;

/**
 * 批量指派：逐条复用 {@link TicketService#assign}（各自独立事务），
 * 单条失败（状态不允许、无权限、不存在）只记录到结果明细，不影响其他工单，返回部分成功结构。
 * 放在独立 Service 而非 TicketService 内部，避免同类自调用绕过 @Transactional 代理。
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class TicketBatchService {

    private static final int MAX_BATCH = 100;

    private final TicketService ticketService;

    public Map<String, Object> batchAssign(TicketBatchDtos.BatchAssignRequest req, LoginUser operator) {
        if (req == null || req.ids() == null || req.ids().isEmpty()) {
            throw new BusinessException(ResultCode.BAD_REQUEST, "请选择要指派的工单");
        }
        if (req.handlerId() == null && req.groupId() == null) {
            throw new BusinessException(ResultCode.BAD_REQUEST, "请选择处理人或处理组");
        }
        // 去重并保持前端勾选顺序；限制单批数量，避免一次请求长时间占用线程
        LinkedHashSet<Long> unique = new LinkedHashSet<>();
        for (Long id : req.ids()) {
            if (id != null) {
                unique.add(id);
            }
        }
        if (unique.isEmpty()) {
            throw new BusinessException(ResultCode.BAD_REQUEST, "请选择要指派的工单");
        }
        if (unique.size() > MAX_BATCH) {
            throw new BusinessException(ResultCode.BAD_REQUEST, "单次批量指派不能超过 " + MAX_BATCH + " 条");
        }
        List<Map<String, Object>> results = new ArrayList<>();
        int success = 0;
        for (Long id : unique) {
            Map<String, Object> item = new LinkedHashMap<>();
            item.put("id", id);
            try {
                TicketDetailVO vo = ticketService.assign(id, req.handlerId(), req.groupId(), req.remark(), operator);
                item.put("success", true);
                item.put("code", 0);
                item.put("title", vo.getTitle());
                item.put("status", vo.getStatus());
                success++;
            } catch (BusinessException e) {
                item.put("success", false);
                item.put("code", e.getCode());
                item.put("message", e.getMessage());
            } catch (Exception e) {
                log.warn("批量指派单条失败: ticketId={}, err={}", id, e.getMessage());
                item.put("success", false);
                item.put("code", ResultCode.INTERNAL_ERROR.getCode());
                item.put("message", "处理失败");
            }
            results.add(item);
        }
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("total", unique.size());
        result.put("success", success);
        result.put("failed", unique.size() - success);
        result.put("results", results);
        return result;
    }
}

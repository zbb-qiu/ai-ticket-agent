package com.itops.ticket.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.itops.ticket.common.PageResult;
import com.itops.ticket.entity.AiInvocationLog;
import com.itops.ticket.mapper.AiInvocationLogMapper;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import java.time.LocalDateTime;

/** AI 调用日志：记录分类/对话/建议/摘要/草稿的耗时与成功状态，便于可观测与成本分析 */
@Service
@RequiredArgsConstructor
public class AiLogService {

    private final AiInvocationLogMapper logMapper;

    @Value("${app.ai.model:deepseek-v4.1-flash-1017}")
    private String defaultModel;

    public String defaultModel() {
        return defaultModel;
    }

    public void record(String scene, String refId, long startMillis, boolean success, String errorMsg) {
        record(scene, defaultModel, refId, startMillis, success, errorMsg, null);
    }

    public void record(String scene, String model, String refId, long startMillis, boolean success,
                       String errorMsg, Integer totalTokens) {
        try {
            AiInvocationLog log = new AiInvocationLog();
            log.setScene(scene);
            log.setModel(model == null || model.isBlank() ? defaultModel : model);
            log.setLatencyMs((int) Math.min(Integer.MAX_VALUE, System.currentTimeMillis() - startMillis));
            log.setSuccess(success ? 1 : 0);
            log.setErrorMsg(errorMsg != null && errorMsg.length() > 480 ? errorMsg.substring(0, 480) : errorMsg);
            log.setRefId(refId);
            log.setTotalTokens(totalTokens);
            log.setCreateTime(LocalDateTime.now());
            logMapper.insert(log);
        } catch (Exception e) {
            // 日志写入失败不能影响 AI 主流程
        }
    }

    public PageResult<AiInvocationLog> page(String scene, long page, long size) {
        LambdaQueryWrapper<AiInvocationLog> wrapper = new LambdaQueryWrapper<AiInvocationLog>()
                .eq(scene != null && !scene.isBlank(), AiInvocationLog::getScene, scene)
                .orderByDesc(AiInvocationLog::getCreateTime)
                .orderByDesc(AiInvocationLog::getId);
        Page<AiInvocationLog> result = logMapper.selectPage(new Page<>(page, Math.min(size, 100)), wrapper);
        return new PageResult<>(result.getRecords(), result.getTotal(), result.getCurrent(), result.getSize(), result.getPages());
    }
}

package com.itops.ticket.mapper;

import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.itops.ticket.entity.Ticket;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;

public interface TicketMapper extends BaseMapper<Ticket> {

    /** 只更新分类列，避免整行覆盖并发修改的其它字段（如抢单写入的 handler_id） */
    default int updateCategory(Long id, String category) {
        return update(null, new LambdaUpdateWrapper<Ticket>()
                .eq(Ticket::getId, id)
                .set(Ticket::getCategory, category));
    }

    /** AI 分类结果回写：类别、置信度、摘要、建议处理组 */
    default int updateClassify(Long id, String category, Double confidence, String summary, Long suggestedGroup) {
        LambdaUpdateWrapper<Ticket> wrapper = new LambdaUpdateWrapper<Ticket>()
                .eq(Ticket::getId, id)
                .set(Ticket::getCategory, category)
                .set(Ticket::getCategoryConfidence, confidence);
        if (summary != null && !summary.isBlank()) {
            wrapper.set(Ticket::getAiSummary, summary.length() > 480 ? summary.substring(0, 480) : summary);
        }
        if (suggestedGroup != null) {
            wrapper.set(Ticket::getAiSuggestedGroup, suggestedGroup);
            // 工单尚未分派时，把 AI 建议组直接落到 group_id，便于抢单池按组过滤
            wrapper.setSql("group_id = COALESCE(group_id, " + suggestedGroup + ")");
        }
        return update(null, wrapper);
    }

    /** SLA 状态条件更新：仅当当前状态低于目标级别才更新，天然幂等，重复消费不会重复推送 */
    @Update("UPDATE ticket SET sla_status = #{target}, update_time = NOW() "
            + "WHERE id = #{id} AND sla_status < #{target} AND status IN (0, 1, 2)")
    int advanceSlaStatus(@Param("id") Long id, @Param("target") int target);

    // ---------- 统计看板聚合 SQL（MySQL 语法，H2 仅测试不触发统计接口） ----------

    @Select("SELECT COUNT(*) AS total, "
            + "SUM(CASE WHEN DATE(create_time) = CURRENT_DATE THEN 1 ELSE 0 END) AS todayNew, "
            + "SUM(CASE WHEN status = 0 THEN 1 ELSE 0 END) AS pending, "
            + "SUM(CASE WHEN status = 1 THEN 1 ELSE 0 END) AS processing, "
            + "SUM(CASE WHEN status = 2 THEN 1 ELSE 0 END) AS waitingAccept, "
            + "SUM(CASE WHEN status = 3 THEN 1 ELSE 0 END) AS resolved, "
            + "SUM(CASE WHEN status = 4 THEN 1 ELSE 0 END) AS closed, "
            + "SUM(CASE WHEN sla_status = 2 THEN 1 ELSE 0 END) AS slaBreach, "
            + "SUM(CASE WHEN sla_status = 1 THEN 1 ELSE 0 END) AS slaWarn, "
            + "SUM(CASE WHEN resolved_time IS NOT NULL THEN 1 ELSE 0 END) AS resolvedCount, "
            + "AVG(CASE WHEN resolved_time IS NOT NULL THEN TIMESTAMPDIFF(MINUTE, create_time, resolved_time) END) AS avgResolveMinutes, "
            + "AVG(satisfaction) AS avgSatisfaction, "
            + "SUM(CASE WHEN satisfaction IS NOT NULL THEN 1 ELSE 0 END) AS ratedCount, "
            + "SUM(CASE WHEN source = 'AI' THEN 1 ELSE 0 END) AS sourceAi "
            + "FROM ticket")
    Map<String, Object> selectOverview();

    @Select("SELECT DATE_FORMAT(create_time, '%Y-%m-%d') AS day, COUNT(*) AS created "
            + "FROM ticket WHERE create_time >= DATE_SUB(CURRENT_DATE, INTERVAL #{days} DAY) GROUP BY day ORDER BY day")
    List<Map<String, Object>> selectTrendCreated(@Param("days") int days);

    @Select("SELECT DATE_FORMAT(resolved_time, '%Y-%m-%d') AS day, COUNT(*) AS resolved "
            + "FROM ticket WHERE resolved_time IS NOT NULL AND resolved_time >= DATE_SUB(CURRENT_DATE, INTERVAL #{days} DAY) "
            + "GROUP BY day ORDER BY day")
    List<Map<String, Object>> selectTrendResolved(@Param("days") int days);

    @Select("SELECT COALESCE(category, '未分类') AS name, COUNT(*) AS value FROM ticket GROUP BY category ORDER BY value DESC")
    List<Map<String, Object>> selectCategoryDist();

    @Select("SELECT priority AS name, COUNT(*) AS value FROM ticket GROUP BY priority ORDER BY priority")
    List<Map<String, Object>> selectPriorityDist();

    @Select("SELECT u.id AS userId, COALESCE(u.nickname, u.username) AS username, COUNT(t.id) AS total, "
            + "SUM(CASE WHEN t.status IN (3, 4) THEN 1 ELSE 0 END) AS resolved, "
            + "AVG(CASE WHEN t.resolved_time IS NOT NULL THEN TIMESTAMPDIFF(MINUTE, t.create_time, t.resolved_time) END) AS avgMinutes, "
            + "AVG(t.satisfaction) AS avgSatisfaction "
            + "FROM ticket t JOIN `user` u ON t.handler_id = u.id "
            + "WHERE t.handler_id IS NOT NULL GROUP BY u.id, u.username, u.nickname ORDER BY total DESC LIMIT 20")
    List<Map<String, Object>> selectWorkload();

    /** 统计看板用：按天统计各状态流转（简化：每日新增 + 每日解决已覆盖趋势） */
    @Select("SELECT COUNT(*) FROM ticket WHERE due_time IS NOT NULL AND resolved_time IS NULL AND status IN (0,1,2) AND due_time < NOW()")
    long countOverdue();

    @Update("UPDATE ticket SET sla_status = 2, update_time = #{now} WHERE id = #{id} AND status IN (0,1,2) AND sla_status < 2")
    int markBreached(@Param("id") Long id, @Param("now") LocalDateTime now);
}

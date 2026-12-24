package com.itops.ticket.controller;

import com.itops.ticket.common.PageResult;
import com.itops.ticket.common.Result;
import com.itops.ticket.dto.AttachmentVO;
import com.itops.ticket.dto.CommentRequest;
import com.itops.ticket.dto.CommentVO;
import com.itops.ticket.dto.RateRequest;
import com.itops.ticket.dto.TicketActionRequest;
import com.itops.ticket.dto.TicketBatchDtos;
import com.itops.ticket.dto.TicketCreateRequest;
import com.itops.ticket.dto.TicketDetailVO;
import com.itops.ticket.dto.TicketQuery;
import com.itops.ticket.dto.TicketRelationDtos;
import com.itops.ticket.dto.TicketStatusRequest;
import com.itops.ticket.dto.TicketUpdateRequest;
import com.itops.ticket.dto.TicketVO;
import com.itops.ticket.dto.TransferRequest;
import com.itops.ticket.entity.KbDocument;
import com.itops.ticket.ratelimit.RateLimit;
import com.itops.ticket.security.SecurityUtils;
import com.itops.ticket.service.AttachmentService;
import com.itops.ticket.service.TicketCommentService;
import com.itops.ticket.service.TicketBatchService;
import com.itops.ticket.service.TicketService;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.MediaType;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.ModelAttribute;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 工单接口（v2）：数据权限在 Service 层按角色/处理组过滤，动作权限用 @PreAuthorize 权限点校验。
 */
@RestController
@RequestMapping("/api/tickets")
@RequiredArgsConstructor
public class TicketController {

    private final TicketService ticketService;
    private final TicketBatchService ticketBatchService;
    private final TicketCommentService commentService;
    private final AttachmentService attachmentService;

    @GetMapping
    public Result<PageResult<TicketVO>> page(@Valid @ModelAttribute TicketQuery query) {
        return Result.ok(ticketService.page(query, SecurityUtils.getLoginUser()));
    }

    /** 抢单池：待处理 + 本组/未分组工单 */
    @GetMapping("/pool")
    @PreAuthorize("hasAuthority('ticket:grab')")
    public Result<PageResult<TicketVO>> pool(@Valid @ModelAttribute TicketQuery query) {
        return Result.ok(ticketService.pool(query, SecurityUtils.getLoginUser()));
    }

    @PostMapping
    @PreAuthorize("hasAuthority('ticket:create')")
    @RateLimit(key = "ticket:create", limit = 30, windowSeconds = 60, dimension = RateLimit.Dimension.USER)
    public Result<TicketDetailVO> create(@Valid @RequestBody TicketCreateRequest request) {
        return Result.ok(ticketService.create(request, SecurityUtils.getLoginUser()));
    }

    @GetMapping("/{id}")
    public Result<TicketDetailVO> detail(@PathVariable Long id) {
        return Result.ok(ticketService.detail(id, SecurityUtils.getLoginUser()));
    }

    @PutMapping("/{id}")
    public Result<TicketVO> update(@PathVariable Long id, @Valid @RequestBody TicketUpdateRequest request) {
        return Result.ok(ticketService.update(id, request, SecurityUtils.getLoginUser()));
    }

    /** 兼容旧版通用状态接口：按目标状态路由到指派/解决/验收/关闭 */
    @PutMapping("/{id}/status")
    public Result<TicketDetailVO> changeStatus(@PathVariable Long id, @Valid @RequestBody TicketStatusRequest request) {
        return Result.ok(ticketService.changeStatus(id, request, SecurityUtils.getLoginUser()));
    }

    /** 批量指派：逐条独立事务执行，返回成功/失败明细（部分成功不整体回滚） */
    @PostMapping("/batch-assign")
    @PreAuthorize("hasAuthority('ticket:assign')")
    public Result<Map<String, Object>> batchAssign(@RequestBody TicketBatchDtos.BatchAssignRequest request) {
        return Result.ok(ticketBatchService.batchAssign(request, SecurityUtils.getLoginUser()));
    }

    @PostMapping("/{id}/assign")
    @PreAuthorize("hasAuthority('ticket:assign')")
    public Result<TicketDetailVO> assign(@PathVariable Long id, @Valid @RequestBody TransferRequest request) {
        return Result.ok(ticketService.assign(id, request.getHandlerId(), request.getGroupId(),
                request.getRemark(), SecurityUtils.getLoginUser()));
    }

    @PostMapping("/{id}/transfer")
    @PreAuthorize("hasAuthority('ticket:transfer')")
    public Result<TicketDetailVO> transfer(@PathVariable Long id, @Valid @RequestBody TransferRequest request) {
        return Result.ok(ticketService.transfer(id, request, SecurityUtils.getLoginUser()));
    }

    @PostMapping("/{id}/resolve")
    @PreAuthorize("hasAuthority('ticket:resolve')")
    public Result<TicketDetailVO> resolve(@PathVariable Long id,
                                          @RequestBody(required = false) TicketActionRequest request) {
        return Result.ok(ticketService.resolve(id, remarkOf(request), SecurityUtils.getLoginUser()));
    }

    @PostMapping("/{id}/accept")
    @PreAuthorize("hasAuthority('ticket:accept')")
    public Result<TicketDetailVO> accept(@PathVariable Long id,
                                         @RequestBody(required = false) TicketActionRequest request) {
        return Result.ok(ticketService.accept(id, remarkOf(request), SecurityUtils.getLoginUser()));
    }

    @PostMapping("/{id}/reject")
    @PreAuthorize("hasAuthority('ticket:accept')")
    public Result<TicketDetailVO> reject(@PathVariable Long id,
                                         @RequestBody(required = false) TicketActionRequest request) {
        return Result.ok(ticketService.reject(id, remarkOf(request), SecurityUtils.getLoginUser()));
    }

    @PostMapping("/{id}/close")
    @PreAuthorize("hasAuthority('ticket:close')")
    public Result<TicketDetailVO> close(@PathVariable Long id,
                                        @RequestBody(required = false) TicketActionRequest request) {
        return Result.ok(ticketService.close(id, remarkOf(request), SecurityUtils.getLoginUser()));
    }

    @PostMapping("/{id}/reopen")
    @PreAuthorize("hasAuthority('ticket:reopen')")
    public Result<TicketDetailVO> reopen(@PathVariable Long id,
                                         @RequestBody(required = false) TicketActionRequest request) {
        return Result.ok(ticketService.reopen(id, remarkOf(request), SecurityUtils.getLoginUser()));
    }

    @PostMapping("/{id}/rate")
    public Result<TicketDetailVO> rate(@PathVariable Long id, @Valid @RequestBody RateRequest request) {
        return Result.ok(ticketService.rate(id, request, SecurityUtils.getLoginUser()));
    }

    /** 手动触发 / 重试 AI 分类（异步分类失败或需要重新分类时调用） */
    @PostMapping("/{id}/classify")
    @PreAuthorize("hasAuthority('ticket:update') or hasAuthority('ticket:resolve')")
    public Result<TicketDetailVO> classify(@PathVariable Long id) {
        return Result.ok(ticketService.classify(id, SecurityUtils.getLoginUser()));
    }

    @GetMapping("/{id}/comments")
    public Result<List<CommentVO>> comments(@PathVariable Long id) {
        return Result.ok(commentService.list(id, SecurityUtils.getLoginUser()));
    }

    @PostMapping("/{id}/comments")
    @PreAuthorize("hasAuthority('ticket:comment')")
    public Result<CommentVO> addComment(@PathVariable Long id, @Valid @RequestBody CommentRequest request) {
        return Result.ok(commentService.add(id, request, SecurityUtils.getLoginUser()));
    }

    /** 上传附件到 MinIO；file 设为非必填，缺参时由业务层返回统一业务码而不是 400 框架错误页 */
    @PostMapping(value = "/{id}/attachments", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public Result<AttachmentVO> uploadAttachment(@PathVariable Long id,
                                                 @RequestParam(value = "file", required = false) MultipartFile file) {
        return Result.ok(attachmentService.upload(id, file, SecurityUtils.getLoginUser()));
    }

    /** 手动触发智能派单（v3.1-H） */
    @PostMapping("/{id}/auto-assign")
    @PreAuthorize("hasAuthority('ticket:assign') or hasAuthority('automation:manage')")
    public Result<Map<String, Object>> autoAssign(@PathVariable Long id) {
        return Result.ok(ticketService.autoAssign(id, SecurityUtils.getLoginUser()));
    }

    /** 关联、子任务与合并（v3.1-I） */
    @GetMapping("/{id}/relations")
    public Result<Map<String, Object>> relations(@PathVariable Long id) {
        return Result.ok(ticketService.relations(id, SecurityUtils.getLoginUser()));
    }

    @PostMapping("/{id}/relations")
    @PreAuthorize("hasAuthority('ticket:link')")
    public Result<Map<String, Object>> addRelation(@PathVariable Long id,
                                                   @RequestBody TicketRelationDtos.RelationRequest request) {
        return Result.ok(ticketService.addRelation(id, request, SecurityUtils.getLoginUser()));
    }

    @DeleteMapping("/relations/{relationId}")
    @PreAuthorize("hasAuthority('ticket:link')")
    public Result<Void> removeRelation(@PathVariable Long relationId) {
        ticketService.removeRelation(relationId, SecurityUtils.getLoginUser());
        return Result.ok(null);
    }

    @PostMapping("/{id}/children")
    @PreAuthorize("hasAuthority('ticket:link')")
    public Result<TicketDetailVO> createChild(@PathVariable Long id,
                                              @RequestBody TicketRelationDtos.ChildRequest request) {
        return Result.ok(ticketService.createChild(id, request, SecurityUtils.getLoginUser()));
    }

    @PostMapping("/{id}/merge")
    @PreAuthorize("hasAuthority('ticket:link')")
    public Result<TicketDetailVO> merge(@PathVariable Long id,
                                        @RequestBody TicketRelationDtos.MergeRequest request) {
        return Result.ok(ticketService.merge(id, request, SecurityUtils.getLoginUser()));
    }

    /** 工单沉淀为知识草稿（v3.1-K） */
    @PostMapping("/{id}/to-kb")
    @PreAuthorize("hasAuthority('kb:review')")
    public Result<Map<String, Object>> toKb(@PathVariable Long id) {
        KbDocument doc = ticketService.toKb(id, SecurityUtils.getLoginUser());
        Map<String, Object> vo = new LinkedHashMap<>();
        vo.put("id", doc.getId());
        vo.put("docName", doc.getDocName());
        vo.put("reviewStatus", doc.getReviewStatus());
        vo.put("status", doc.getStatus());
        return Result.ok(vo);
    }

    private String remarkOf(TicketActionRequest request) {
        return request == null ? null : request.getRemark();
    }
}

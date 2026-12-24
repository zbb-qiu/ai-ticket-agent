package com.itops.ticket.catalog;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.itops.ticket.common.BusinessException;
import com.itops.ticket.common.ResultCode;
import com.itops.ticket.dto.CatalogDtos;
import com.itops.ticket.dto.TicketCreateRequest;
import com.itops.ticket.entity.ApprovalTemplate;
import com.itops.ticket.entity.ServiceCatalog;
import com.itops.ticket.entity.Ticket;
import com.itops.ticket.entity.User;
import com.itops.ticket.mapper.ApprovalTemplateMapper;
import com.itops.ticket.mapper.ServiceCatalogMapper;
import com.itops.ticket.mapper.UserMapper;
import com.itops.ticket.security.LoginUser;
import com.itops.ticket.service.AuditService;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * 服务目录：目录项维护 + 动态表单（form_schema）校验与提单渲染。
 * 字段类型仅支持白名单，键名限制为字母数字下划线，避免任意结构注入。
 */
@Service
@RequiredArgsConstructor
public class ServiceCatalogService {

    private static final Set<String> FIELD_TYPES = Set.of("text", "textarea", "select", "radio", "number", "date");
    private static final Pattern KEY_PATTERN = Pattern.compile("^[a-zA-Z0-9_]{1,32}$");
    private static final int MAX_FIELDS = 20;

    private final ServiceCatalogMapper catalogMapper;
    private final ApprovalTemplateMapper approvalTemplateMapper;
    private final UserMapper userMapper;
    private final ObjectMapper objectMapper;
    private final AuditService auditService;

    // ==================== 查询 ====================

    public List<Map<String, Object>> listEnabled(String category) {
        List<ServiceCatalog> list = catalogMapper.selectList(new LambdaQueryWrapper<ServiceCatalog>()
                .eq(ServiceCatalog::getEnabled, 1)
                .eq(StringUtils.hasText(category), ServiceCatalog::getCategory, category)
                .orderByAsc(ServiceCatalog::getSort).orderByAsc(ServiceCatalog::getId));
        return list.stream().map(this::toVo).toList();
    }

    public List<Map<String, Object>> listAll() {
        return catalogMapper.selectList(new LambdaQueryWrapper<ServiceCatalog>()
                        .orderByAsc(ServiceCatalog::getSort).orderByAsc(ServiceCatalog::getId))
                .stream().map(this::toVo).toList();
    }

    public Map<String, Object> detail(Long id) {
        return toVo(require(id));
    }

    // ==================== 管理 ====================

    @Transactional
    public Map<String, Object> save(Long id, CatalogDtos.SaveRequest req, LoginUser operator) {
        if (req == null || !StringUtils.hasText(req.name())) {
            throw new BusinessException(ResultCode.BAD_REQUEST, "目录名称不能为空");
        }
        List<Map<String, Object>> schema = req.formSchema() == null ? List.of() : req.formSchema();
        validateSchema(schema);
        String schemaJson;
        try {
            schemaJson = objectMapper.writeValueAsString(schema);
        } catch (Exception e) {
            throw new BusinessException(ResultCode.BAD_REQUEST, "表单定义不是合法 JSON");
        }
        Long approvalTemplateId = req.approvalTemplateId();
        if (approvalTemplateId != null) {
            ApprovalTemplate template = approvalTemplateMapper.selectById(approvalTemplateId);
            if (template == null || template.getEnabled() == null || template.getEnabled() != 1) {
                throw new BusinessException(ResultCode.BAD_REQUEST, "绑定的审批模板不存在或已停用");
            }
            if (!"SERVICE_REQUEST".equalsIgnoreCase(template.getBizType())) {
                throw new BusinessException(ResultCode.BAD_REQUEST, "服务目录只能绑定业务类型为 SERVICE_REQUEST 的审批模板");
            }
        }
        LocalDateTime now = LocalDateTime.now();
        ServiceCatalog catalog;
        if (id == null) {
            catalog = new ServiceCatalog();
            catalog.setCreateTime(now);
        } else {
            catalog = require(id);
        }
        catalog.setName(req.name().trim());
        catalog.setCategory(StringUtils.hasText(req.category()) ? req.category().trim() : "其他");
        catalog.setDescription(req.description());
        catalog.setFormSchema(schemaJson);
        catalog.setDefaultPriority(req.defaultPriority() == null ? 1 : req.defaultPriority());
        catalog.setDefaultGroupId(req.defaultGroupId());
        catalog.setApprovalTemplateId(approvalTemplateId);
        catalog.setEnabled(req.enabled() == null ? 1 : (req.enabled() ? 1 : 0));
        catalog.setSort(req.sort() == null ? 0 : req.sort());
        catalog.setUpdateTime(now);
        if (id == null) {
            catalogMapper.insert(catalog);
        } else {
            catalogMapper.updateById(catalog);
        }
        auditService.record("CATALOG_SAVE", "CATALOG", String.valueOf(catalog.getId()), "保存服务目录项 " + catalog.getName());
        return toVo(catalog);
    }

    public void setStatus(Long id, boolean enabled) {
        ServiceCatalog catalog = require(id);
        catalog.setEnabled(enabled ? 1 : 0);
        catalog.setUpdateTime(LocalDateTime.now());
        catalogMapper.updateById(catalog);
    }

    @Transactional
    public void remove(Long id, LoginUser operator) {
        ServiceCatalog catalog = require(id);
        catalogMapper.deleteById(id);
        auditService.record("CATALOG_DELETE", "CATALOG", String.valueOf(id), "删除服务目录项 " + catalog.getName());
    }

    // ==================== 提单渲染与校验 ====================

    /**
     * 按目录项补全工单：校验动态表单、填充默认优先级/处理组、生成标题与描述并把表单内容追加到描述末尾。
     * 由 TicketService.create 在 catalogId 非空时调用。
     */
    public void applyCatalog(Ticket ticket, TicketCreateRequest req, LoginUser operator) {
        ServiceCatalog catalog = require(req.getCatalogId());
        if (catalog.getEnabled() == null || catalog.getEnabled() != 1) {
            throw new BusinessException(ResultCode.BAD_REQUEST, "该服务目录项已停用");
        }
        List<Map<String, Object>> schema = parseSchema(catalog.getFormSchema());
        Map<String, Object> data = req.getFormData() == null ? Map.of() : req.getFormData();
        StringBuilder detail = new StringBuilder();
        for (Map<String, Object> field : schema) {
            String key = String.valueOf(field.get("key"));
            String label = String.valueOf(field.get("label"));
            String type = String.valueOf(field.get("type"));
            boolean required = Boolean.TRUE.equals(field.get("required"));
            Object raw = data.get(key);
            String value = raw == null ? "" : String.valueOf(raw).trim();
            if (required && value.isEmpty()) {
                throw new BusinessException(ResultCode.BAD_REQUEST, "请填写「" + label + "」");
            }
            if (!value.isEmpty()) {
                if (("select".equals(type) || "radio".equals(type)) && !optionsOf(field).contains(value)) {
                    throw new BusinessException(ResultCode.BAD_REQUEST, "「" + label + "」的取值不在可选范围内");
                }
                if ("number".equals(type)) {
                    try {
                        Double.parseDouble(value);
                    } catch (NumberFormatException e) {
                        throw new BusinessException(ResultCode.BAD_REQUEST, "「" + label + "」必须为数字");
                    }
                }
                detail.append(label).append("：").append(value).append("\n");
            }
        }
        String title = StringUtils.hasText(req.getTitle())
                ? req.getTitle().trim()
                : catalog.getName() + " - " + displayName(operator);
        String description = StringUtils.hasText(req.getDescription())
                ? req.getDescription().trim()
                : "服务目录申请：" + catalog.getName();
        if (detail.length() > 0) {
            description = description + "\n\n【服务目录： " + catalog.getName() + "】\n" + detail;
        }
        ticket.setCatalogId(catalog.getId());
        ticket.setTitle(title);
        ticket.setDescription(description);
        ticket.setPriority(req.getPriority() != null ? req.getPriority()
                : (catalog.getDefaultPriority() == null ? 1 : catalog.getDefaultPriority()));
        ticket.setGroupId(req.getGroupId() != null ? req.getGroupId() : catalog.getDefaultGroupId());
        try {
            ticket.setFormData(objectMapper.writeValueAsString(data));
        } catch (Exception e) {
            ticket.setFormData("{}");
        }
    }

    /** 返回目录项绑定的审批模板 ID（无审批返回 null） */
    public Long approvalTemplateIdOf(Long catalogId) {
        if (catalogId == null) {
            return null;
        }
        ServiceCatalog catalog = catalogMapper.selectById(catalogId);
        return catalog == null ? null : catalog.getApprovalTemplateId();
    }

    /** 仅返回目录名称，供工单详情展示来源，不存在时返回 null 不抛异常 */
    public String nameOf(Long id) {
        if (id == null) {
            return null;
        }
        ServiceCatalog catalog = catalogMapper.selectById(id);
        return catalog == null ? null : catalog.getName();
    }

    public List<Map<String, Object>> parseSchema(String json) {
        if (!StringUtils.hasText(json)) {
            return List.of();
        }
        try {
            return objectMapper.readValue(json, new TypeReference<List<Map<String, Object>>>() {
            });
        } catch (Exception e) {
            return List.of();
        }
    }

    private void validateSchema(List<Map<String, Object>> schema) {
        if (schema.size() > MAX_FIELDS) {
            throw new BusinessException(ResultCode.BAD_REQUEST, "单目录字段数不能超过 " + MAX_FIELDS);
        }
        Set<String> keys = new java.util.HashSet<>();
        for (Map<String, Object> field : schema) {
            String key = field.get("key") == null ? "" : String.valueOf(field.get("key"));
            String label = field.get("label") == null ? "" : String.valueOf(field.get("label"));
            String type = field.get("type") == null ? "" : String.valueOf(field.get("type"));
            if (!KEY_PATTERN.matcher(key).matches()) {
                throw new BusinessException(ResultCode.BAD_REQUEST, "字段 key 只能由字母、数字、下划线组成且不超过 32 位");
            }
            if (!keys.add(key)) {
                throw new BusinessException(ResultCode.BAD_REQUEST, "字段 key 重复：" + key);
            }
            if (!StringUtils.hasText(label)) {
                throw new BusinessException(ResultCode.BAD_REQUEST, "字段 label 不能为空");
            }
            if (!FIELD_TYPES.contains(type)) {
                throw new BusinessException(ResultCode.BAD_REQUEST, "不支持的字段类型：" + type);
            }
            if (("select".equals(type) || "radio".equals(type)) && optionsOf(field).isEmpty()) {
                throw new BusinessException(ResultCode.BAD_REQUEST, "字段「" + label + "」必须配置选项");
            }
        }
    }

    @SuppressWarnings("unchecked")
    private List<String> optionsOf(Map<String, Object> field) {
        Object options = field.get("options");
        List<String> result = new ArrayList<>();
        if (options instanceof List<?> list) {
            for (Object o : list) {
                if (o != null) {
                    result.add(String.valueOf(o));
                }
            }
        }
        return result;
    }

    private Map<String, Object> toVo(ServiceCatalog catalog) {
        Map<String, Object> vo = new LinkedHashMap<>();
        vo.put("id", catalog.getId());
        vo.put("name", catalog.getName());
        vo.put("category", catalog.getCategory());
        vo.put("description", catalog.getDescription());
        vo.put("formSchema", parseSchema(catalog.getFormSchema()));
        vo.put("defaultPriority", catalog.getDefaultPriority());
        vo.put("defaultGroupId", catalog.getDefaultGroupId());
        vo.put("approvalTemplateId", catalog.getApprovalTemplateId());
        vo.put("enabled", catalog.getEnabled());
        vo.put("sort", catalog.getSort());
        vo.put("createTime", catalog.getCreateTime());
        vo.put("updateTime", catalog.getUpdateTime());
        return vo;
    }

    private ServiceCatalog require(Long id) {
        ServiceCatalog catalog = catalogMapper.selectById(id);
        if (catalog == null) {
            throw new BusinessException(ResultCode.NOT_FOUND, "服务目录项不存在");
        }
        return catalog;
    }

    private String displayName(LoginUser operator) {
        User user = userMapper.selectById(operator.getId());
        if (user != null && StringUtils.hasText(user.getNickname())) {
            return user.getNickname();
        }
        return operator.getUsername();
    }
}

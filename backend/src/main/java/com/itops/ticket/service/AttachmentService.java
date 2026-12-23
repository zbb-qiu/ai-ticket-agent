package com.itops.ticket.service;

import com.itops.ticket.cache.TicketCache;
import com.itops.ticket.common.BusinessException;
import com.itops.ticket.common.ResultCode;
import com.itops.ticket.dto.AttachmentVO;
import com.itops.ticket.entity.Ticket;
import com.itops.ticket.entity.TicketAttachment;
import com.itops.ticket.mapper.TicketAttachmentMapper;
import com.itops.ticket.mapper.TicketMapper;
import com.itops.ticket.security.LoginUser;
import io.minio.BucketExistsArgs;
import io.minio.GetObjectArgs;
import io.minio.GetObjectResponse;
import io.minio.MakeBucketArgs;
import io.minio.MinioClient;
import io.minio.PutObjectArgs;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;
import org.springframework.web.multipart.MultipartFile;

import java.io.InputStream;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;

/**
 * 工单附件：上传到 MinIO（私有桶，不暴露公网 URL），下载时由后端鉴权后流式转发。
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class AttachmentService {

    /** 白名单校验扩展名，防止上传可执行脚本等危险文件 */
    private static final Set<String> ALLOWED_EXTENSIONS = Set.of(
            "png", "jpg", "jpeg", "gif", "webp",
            "pdf", "txt", "log", "csv",
            "doc", "docx", "xls", "xlsx", "zip"
    );

    private final TicketMapper ticketMapper;
    private final TicketAttachmentMapper attachmentMapper;
    private final MinioClient minioClient;
    private final TicketCache ticketCache;

    @Value("${app.minio.bucket}")
    private String bucket;

    @Value("${app.minio.max-file-size}")
    private long maxFileSize;

    private volatile boolean bucketReady = false;

    @Transactional
    public AttachmentVO upload(Long ticketId, MultipartFile file, LoginUser operator) {
        Ticket ticket = ticketMapper.selectById(ticketId);
        if (ticket == null) {
            throw new BusinessException(ResultCode.TICKET_NOT_FOUND);
        }
        if (!operator.isManager()
                && !operator.getId().equals(ticket.getCreatorId())
                && !operator.getId().equals(ticket.getHandlerId())) {
            throw new BusinessException(ResultCode.FORBIDDEN, "只有创建人、处理人或管理员可以上传附件");
        }
        if (file == null || file.isEmpty()) {
            throw new BusinessException(ResultCode.BAD_REQUEST, "附件不能为空");
        }
        if (file.getSize() > maxFileSize) {
            throw new BusinessException(ResultCode.BAD_REQUEST,
                    "附件大小不能超过 " + (maxFileSize / 1024 / 1024) + "MB");
        }

        String originalName = sanitizeFileName(file.getOriginalFilename());
        String ext = extensionOf(originalName);
        if (!ALLOWED_EXTENSIONS.contains(ext)) {
            throw new BusinessException(ResultCode.BAD_REQUEST,
                    "不支持的文件类型" + (ext.isEmpty() ? "（缺少扩展名）" : "：" + ext));
        }

        // 对象名用 UUID 生成，避免中文/特殊字符与路径穿越问题；原始文件名只存 DB
        String objectName = "ticket/" + ticketId + "/" + UUID.randomUUID().toString().replace("-", "") + "." + ext;
        try {
            ensureBucket();
            try (InputStream in = file.getInputStream()) {
                minioClient.putObject(PutObjectArgs.builder()
                        .bucket(bucket)
                        .object(objectName)
                        .stream(in, file.getSize(), -1)
                        .contentType(StringUtils.hasText(file.getContentType())
                                ? file.getContentType() : "application/octet-stream")
                        .build());
            }
        } catch (Exception e) {
            log.error("附件上传 MinIO 失败: ticketId={}, fileName={}", ticketId, originalName, e);
            throw new BusinessException(ResultCode.INTERNAL_ERROR, "附件上传失败，请稍后重试");
        }

        TicketAttachment attachment = new TicketAttachment();
        attachment.setTicketId(ticketId);
        attachment.setFileName(originalName);
        attachment.setFileUrl(bucket + "/" + objectName);
        attachmentMapper.insert(attachment);

        // 工单详情缓存里包含附件列表，上传成功后必须失效
        ticketCache.evict(ticketId);
        return toVO(attachmentMapper.selectById(attachment.getId()));
    }

    public AttachmentDownload download(Long attachmentId) {
        TicketAttachment attachment = attachmentMapper.selectById(attachmentId);
        if (attachment == null) {
            throw new BusinessException(ResultCode.NOT_FOUND, "附件不存在");
        }
        String prefix = bucket + "/";
        String fileUrl = attachment.getFileUrl();
        String objectName = fileUrl.startsWith(prefix) ? fileUrl.substring(prefix.length()) : fileUrl;
        try {
            GetObjectResponse response = minioClient.getObject(GetObjectArgs.builder()
                    .bucket(bucket)
                    .object(objectName)
                    .build());
            return new AttachmentDownload(attachment.getFileName(), response);
        } catch (Exception e) {
            log.error("附件下载 MinIO 失败: attachmentId={}, object={}", attachmentId, objectName, e);
            throw new BusinessException(ResultCode.INTERNAL_ERROR, "附件下载失败，请稍后重试");
        }
    }

    /** 桶不存在时自动创建；成功后置位避免每次上传都探测 */
    private void ensureBucket() throws Exception {
        if (bucketReady) {
            return;
        }
        synchronized (this) {
            if (bucketReady) {
                return;
            }
            boolean exists = minioClient.bucketExists(BucketExistsArgs.builder().bucket(bucket).build());
            if (!exists) {
                minioClient.makeBucket(MakeBucketArgs.builder().bucket(bucket).build());
                log.info("MinIO 桶已自动创建: {}", bucket);
            }
            bucketReady = true;
        }
    }

    private String sanitizeFileName(String rawName) {
        String name = StringUtils.cleanPath(Objects.requireNonNullElse(rawName, ""));
        // 部分浏览器会带上客户端路径，只保留最后一段文件名
        int slash = Math.max(name.lastIndexOf('/'), name.lastIndexOf('\\'));
        name = (slash >= 0 ? name.substring(slash + 1) : name).trim();
        if (!StringUtils.hasText(name) || name.length() > 200) {
            throw new BusinessException(ResultCode.BAD_REQUEST, "文件名不合法或过长");
        }
        return name;
    }

    private String extensionOf(String fileName) {
        int dot = fileName.lastIndexOf('.');
        if (dot < 0 || dot == fileName.length() - 1) {
            return "";
        }
        return fileName.substring(dot + 1).toLowerCase();
    }

    private AttachmentVO toVO(TicketAttachment attachment) {
        return new AttachmentVO(attachment.getId(), attachment.getTicketId(),
                attachment.getFileName(), attachment.getCreateTime());
    }

    /** 下载结果：文件名 + MinIO 对象流（由 Controller 流式写回并在结束后关闭） */
    public record AttachmentDownload(String fileName, InputStream inputStream) {
    }
}

package com.itops.ticket.controller;

import com.itops.ticket.service.AttachmentService;
import com.itops.ticket.service.AttachmentService.AttachmentDownload;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.servlet.mvc.method.annotation.StreamingResponseBody;

import java.io.InputStream;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;

@RestController
@RequestMapping("/api/attachments")
@RequiredArgsConstructor
public class AttachmentController {

    private final AttachmentService attachmentService;

    /**
     * 流式转发下载：桶是私有的，不返回 MinIO 直链，由后端鉴权后转发。
     * filename* 用 RFC 5987 编码，保证中文文件名下载不乱码。
     */
    @GetMapping("/{id}")
    public ResponseEntity<StreamingResponseBody> download(@PathVariable Long id) {
        AttachmentDownload download = attachmentService.download(id);
        String encodedName = URLEncoder.encode(download.fileName(), StandardCharsets.UTF_8).replace("+", "%20");
        StreamingResponseBody body = outputStream -> {
            try (InputStream in = download.inputStream()) {
                in.transferTo(outputStream);
            }
        };
        return ResponseEntity.ok()
                .contentType(MediaType.APPLICATION_OCTET_STREAM)
                .header(HttpHeaders.CONTENT_DISPOSITION, "attachment; filename*=UTF-8''" + encodedName)
                .body(body);
    }
}

package ru.net.messenger.web;

import org.springframework.core.io.Resource;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;
import ru.net.messenger.connector.ConnectorRegistry;
import ru.net.messenger.dto.AttachmentDto;
import ru.net.messenger.service.FileService;

import java.nio.charset.StandardCharsets;

@RestController
@RequestMapping("/api/files")
public class FileController {

    private final FileService fileService;
    private final ConnectorRegistry connectorRegistry;

    public FileController(FileService fileService, ConnectorRegistry connectorRegistry) {
        this.fileService = fileService;
        this.connectorRegistry = connectorRegistry;
    }

    @PostMapping(consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    @ResponseStatus(HttpStatus.CREATED)
    public AttachmentDto upload(
            @AuthenticationPrincipal Long userId,
            @RequestParam Long messageId,
            @RequestParam("file") MultipartFile file
    ) {
        FileService.UploadedAttachment uploaded = fileService.uploadWithTarget(userId, messageId, file);
        try {
            connectorRegistry.getRequired(uploaded.account().getProvider()).sendAttachment(
                    uploaded.account(),
                    uploaded.externalChatId(),
                    uploaded.storedPath(),
                    uploaded.originalName(),
                    null
            );
        } catch (RuntimeException e) {
            fileService.deleteUploadedAttachment(uploaded.dto().id(), uploaded.storedPath());
            throw e;
        }
        return uploaded.dto();
    }

    @GetMapping("/{id}")
    public ResponseEntity<Resource> download(
            @AuthenticationPrincipal Long userId,
            @PathVariable Long id
    ) {
        FileService.DownloadFile file = fileService.loadOwnedFile(userId, id);
        ContentDisposition disposition = ContentDisposition.attachment()
                .filename(file.fileName(), StandardCharsets.UTF_8)
                .build();

        return ResponseEntity.ok()
                .header(HttpHeaders.CONTENT_DISPOSITION, disposition.toString())
                .header("X-Content-Type-Options", "nosniff")
                .contentType(MediaType.APPLICATION_OCTET_STREAM)
                .body(file.resource());
    }
}

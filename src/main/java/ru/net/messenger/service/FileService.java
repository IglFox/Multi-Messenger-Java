package ru.net.messenger.service;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.io.PathResource;
import org.springframework.core.io.Resource;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.multipart.MultipartFile;
import org.springframework.web.server.ResponseStatusException;
import ru.net.messenger.domain.Attachment;
import ru.net.messenger.domain.Message;
import ru.net.messenger.dto.AttachmentDto;
import ru.net.messenger.repo.AttachmentRepository;
import ru.net.messenger.repo.MessageRepository;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.InvalidPathException;
import java.nio.file.Path;
import java.util.UUID;

@Service
public class FileService {

    private static final Logger log = LoggerFactory.getLogger(FileService.class);
    private static final long MAX_FILE_SIZE_BYTES = 10 * 1024 * 1024; // 10 MB

    private final AttachmentRepository attachmentRepository;
    private final MessageRepository messageRepository;
    private final TransactionTemplate transactionTemplate;
    private final Path uploadsDir;

    public FileService(
            AttachmentRepository attachmentRepository,
            MessageRepository messageRepository,
            TransactionTemplate transactionTemplate,
            @Value("${app.storage.uploads-dir}") String uploadsDir
    ) {
        this.attachmentRepository = attachmentRepository;
        this.messageRepository = messageRepository;
        this.transactionTemplate = transactionTemplate;
        this.uploadsDir = Path.of(uploadsDir).toAbsolutePath().normalize();
    }

    public AttachmentDto upload(Long userId, Long messageId, MultipartFile file) {
        if (file == null || file.isEmpty()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "File is empty");
        }
        if (file.getSize() > MAX_FILE_SIZE_BYTES) {
            throw new ResponseStatusException(HttpStatus.PAYLOAD_TOO_LARGE, "File exceeds 10 MB limit");
        }

        // Проверяем владение сообщением в короткой транзакции до дискового I/O
        transactionTemplate.executeWithoutResult(status -> findOwnedMessage(userId, messageId));

        String originalName = sanitizeOriginalFilename(file.getOriginalFilename());
        String safeStorageSuffix = originalName.replaceAll("[^a-zA-Z0-9._-]", "_");
        String storedName = UUID.randomUUID() + "_" + safeStorageSuffix;

        Path target;
        try {
            Files.createDirectories(uploadsDir);
            target = uploadsDir.resolve(storedName).normalize();
            if (!target.startsWith(uploadsDir)) {
                throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Invalid file path");
            }
            file.transferTo(target);
        } catch (IOException e) {
            throw new IllegalStateException("Failed to store file", e);
        }

        String rawMime = file.getContentType();
        String mimeType = (rawMime != null && !rawMime.isBlank()) ? rawMime : "application/octet-stream";
        if (mimeType.length() > 120) {
            mimeType = mimeType.substring(0, 120);
        }
        final String resolvedMime = mimeType;

        try {
            return transactionTemplate.execute(status -> {
                Message message = findOwnedMessage(userId, messageId);
                Attachment saved = attachmentRepository.save(new Attachment(
                        message,
                        originalName,
                        resolvedMime,
                        file.getSize(),
                        target.toString()
                ));
                return AttachmentDto.from(saved);
            });
        } catch (RuntimeException | Error ex) {
            try {
                Files.deleteIfExists(target);
            } catch (IOException cleanupEx) {
                log.warn("Failed to delete orphan uploaded file {}", target, cleanupEx);
            }
            throw ex;
        }
    }

    @Transactional(readOnly = true)
    public DownloadFile loadOwnedFile(Long userId, Long attachmentId) {
        Attachment attachment = attachmentRepository.findById(attachmentId)
                .filter(a -> a.getMessage().getChat().getConnectedAccount().getUser().getId().equals(userId))
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Attachment not found"));

        Path path;
        try {
            path = Path.of(attachment.getStoragePath()).toAbsolutePath().normalize();
        } catch (InvalidPathException e) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "File not found on disk");
        }

        if (!path.startsWith(uploadsDir) || !Files.isRegularFile(path)) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "File not found on disk");
        }
        return new DownloadFile(
                sanitizeOriginalFilename(attachment.getFileName()),
                attachment.getMimeType(),
                new PathResource(path)
        );
    }

    private Message findOwnedMessage(Long userId, Long messageId) {
        return messageRepository.findById(messageId)
                .filter(m -> m.getChat().getConnectedAccount().getUser().getId().equals(userId))
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Message not found"));
    }

    private String sanitizeOriginalFilename(String rawFilename) {
        if (rawFilename == null || rawFilename.isBlank()) {
            return "file";
        }
        int lastSlash = Math.max(rawFilename.lastIndexOf('/'), rawFilename.lastIndexOf('\\'));
        String baseName = lastSlash >= 0 ? rawFilename.substring(lastSlash + 1) : rawFilename;
        String cleaned = baseName.replaceAll("[\\p{Cntrl}\\\\/:*?\"<>|]", "_").trim();
        if (cleaned.isEmpty() || ".".equals(cleaned) || "..".equals(cleaned)) {
            return "file";
        }
        return cleaned.length() > 200 ? cleaned.substring(0, 200) : cleaned;
    }

    public record DownloadFile(String fileName, String mimeType, Resource resource) {
    }
}

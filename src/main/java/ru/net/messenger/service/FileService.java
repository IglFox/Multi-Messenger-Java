package ru.net.messenger.service;

import org.hibernate.Hibernate;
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
import ru.net.messenger.domain.ConnectedAccount;
import ru.net.messenger.domain.Message;
import ru.net.messenger.dto.AttachmentDto;
import ru.net.messenger.repo.AttachmentRepository;
import ru.net.messenger.repo.MessageRepository;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.InvalidPathException;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.List;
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
        return uploadWithTarget(userId, messageId, file).dto();
    }

    public UploadedAttachment uploadWithTarget(Long userId, Long messageId, MultipartFile file) {
        if (file == null || file.isEmpty()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "File is empty");
        }
        if (file.getSize() > MAX_FILE_SIZE_BYTES) {
            throw new ResponseStatusException(HttpStatus.PAYLOAD_TOO_LARGE, "File exceeds 10 MB limit");
        }

        // Проверяем владение сообщением в короткой транзакции до дискового I/O
        transactionTemplate.executeWithoutResult(status -> findOwnedMessage(userId, messageId));

        String originalName = sanitizeOriginalFilename(file.getOriginalFilename());
        Path target = resolveTargetPath(originalName);
        try {
            Files.createDirectories(uploadsDir);
            file.transferTo(target);
        } catch (IOException e) {
            throw new IllegalStateException("Failed to store file", e);
        }

        String resolvedMime = normalizeMimeType(file.getContentType());

        try {
            return transactionTemplate.execute(status -> {
                Message message = findOwnedMessage(userId, messageId);
                ConnectedAccount account = (ConnectedAccount) Hibernate.unproxy(message.getChat().getConnectedAccount());
                Hibernate.initialize(account.getUser());
                String externalChatId = message.getChat().getExternalChatId();

                Attachment saved = attachmentRepository.save(new Attachment(
                        message,
                        originalName,
                        resolvedMime,
                        file.getSize(),
                        target.toString()
                ));
                return new UploadedAttachment(AttachmentDto.from(saved), account, externalChatId, target, originalName);
            });
        } catch (RuntimeException | Error ex) {
            deleteQuietly(target);
            throw ex;
        }
    }

    /**
     * Сохраняет входящий файл (например, скачанный из TDLib) в uploadsDir и привязывает его к сообщению.
     */
    public AttachmentDto storeLocalAttachment(Long messageId, Path sourceFile, String rawFileName, String rawMimeType) {
        if (sourceFile == null || !Files.isRegularFile(sourceFile)) {
            return null;
        }
        String originalName = sanitizeOriginalFilename(rawFileName);
        Path target = resolveTargetPath(originalName);
        long sizeBytes;
        try {
            if (Files.size(sourceFile) > MAX_FILE_SIZE_BYTES) {
                log.warn("Incoming attachment {} exceeds 10 MB limit, skipping", sourceFile);
                return null;
            }
            Files.createDirectories(uploadsDir);
            Files.copy(sourceFile, target, StandardCopyOption.REPLACE_EXISTING);
            sizeBytes = Files.size(target);
        } catch (IOException e) {
            log.warn("Failed to copy incoming attachment {}: {}", sourceFile, e.getMessage());
            deleteQuietly(target);
            return null;
        }

        String resolvedMime = normalizeMimeType(rawMimeType);
        try {
            return transactionTemplate.execute(status -> {
                Message message = messageRepository.findById(messageId).orElse(null);
                if (message == null) {
                    return null;
                }
                Attachment saved = attachmentRepository.save(new Attachment(
                        message,
                        originalName,
                        resolvedMime,
                        sizeBytes,
                        target.toString()
                ));
                return AttachmentDto.from(saved);
            });
        } catch (RuntimeException | Error ex) {
            deleteQuietly(target);
            throw ex;
        }
    }

    public String saveAvatarBytes(String key, byte[] bytes) {
        if (bytes == null || bytes.length == 0 || bytes.length > MAX_FILE_SIZE_BYTES) {
            return null;
        }
        String safeKey = key.replaceAll("[^a-zA-Z0-9._-]", "_");
        Path avatarsDir = uploadsDir.resolve("avatars").normalize();
        Path target = avatarsDir.resolve(safeKey + ".img").normalize();
        if (!target.startsWith(avatarsDir)) {
            return null;
        }
        try {
            Files.createDirectories(avatarsDir);
            Files.write(target, bytes);
            return target.toString();
        } catch (IOException e) {
            log.debug("Failed to save avatar {}: {}", safeKey, e.getMessage());
            return null;
        }
    }

    public String copyAvatarFile(String key, Path sourceFile) {
        if (sourceFile == null || !Files.isRegularFile(sourceFile)) {
            return null;
        }
        String safeKey = key.replaceAll("[^a-zA-Z0-9._-]", "_");
        Path avatarsDir = uploadsDir.resolve("avatars").normalize();
        Path target = avatarsDir.resolve(safeKey + ".img").normalize();
        if (!target.startsWith(avatarsDir)) {
            return null;
        }
        try {
            if (Files.size(sourceFile) > MAX_FILE_SIZE_BYTES) {
                return null;
            }
            Files.createDirectories(avatarsDir);
            Files.copy(sourceFile, target, StandardCopyOption.REPLACE_EXISTING);
            return target.toString();
        } catch (IOException e) {
            log.debug("Failed to copy avatar {}: {}", safeKey, e.getMessage());
            return null;
        }
    }

    public Resource loadAvatarResource(String avatarPath) {
        if (avatarPath == null || avatarPath.isBlank()) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Avatar not found");
        }
        Path path = Path.of(avatarPath).toAbsolutePath().normalize();
        if (!path.startsWith(uploadsDir) || !Files.isRegularFile(path)) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Avatar file not found");
        }
        return new PathResource(path);
    }

    public void deleteUploadedAttachment(Long attachmentId, Path storedPath) {
        if (attachmentId != null) {
            try {
                transactionTemplate.executeWithoutResult(status -> attachmentRepository.deleteById(attachmentId));
            } catch (Exception e) {
                log.warn("Failed to rollback attachment {} in DB: {}", attachmentId, e.getMessage());
            }
        }
        deleteQuietly(storedPath);
    }

    private Path resolveTargetPath(String originalName) {
        String safeStorageSuffix = originalName.replaceAll("[^a-zA-Z0-9._-]", "_");
        String storedName = UUID.randomUUID() + "_" + safeStorageSuffix;
        Path target = uploadsDir.resolve(storedName).normalize();
        if (!target.startsWith(uploadsDir)) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Invalid file path");
        }
        return target;
    }

    private String normalizeMimeType(String rawMime) {
        String mimeType = (rawMime != null && !rawMime.isBlank()) ? rawMime.trim() : "application/octet-stream";
        return mimeType.length() > 120 ? mimeType.substring(0, 120) : mimeType;
    }

    public void deleteFilesQuietly(List<String> storagePaths) {
        if (storagePaths == null || storagePaths.isEmpty()) {
            return;
        }
        for (String rawPath : storagePaths) {
            if (rawPath == null || rawPath.isBlank()) {
                continue;
            }
            try {
                Path path = Path.of(rawPath).toAbsolutePath().normalize();
                if (path.startsWith(uploadsDir)) {
                    Files.deleteIfExists(path);
                }
            } catch (InvalidPathException | IOException e) {
                log.warn("Failed to delete attachment file {}: {}", rawPath, e.getMessage());
            }
        }
    }

    private void deleteQuietly(Path target) {
        try {
            Files.deleteIfExists(target);
        } catch (IOException cleanupEx) {
            log.warn("Failed to delete orphan uploaded file {}", target, cleanupEx);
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

    public record UploadedAttachment(
            AttachmentDto dto,
            ConnectedAccount account,
            String externalChatId,
            Path storedPath,
            String originalName
    ) {
    }
}

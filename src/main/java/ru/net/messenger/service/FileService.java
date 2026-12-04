package ru.net.messenger.service;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.io.PathResource;
import org.springframework.core.io.Resource;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.multipart.MultipartFile;
import org.springframework.web.server.ResponseStatusException;
import ru.net.messenger.domain.Attachment;
import ru.net.messenger.domain.Message;
import ru.net.messenger.dto.AttachmentDto;
import ru.net.messenger.repo.AttachmentRepository;
import ru.net.messenger.repo.MessageRepository;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.UUID;

@Service
public class FileService {

    private static final long MAX_FILE_SIZE_BYTES = 10 * 1024 * 1024; // 10 MB

    private final AttachmentRepository attachmentRepository;
    private final MessageRepository messageRepository;
    private final Path uploadsDir;

    public FileService(
            AttachmentRepository attachmentRepository,
            MessageRepository messageRepository,
            @Value("${app.storage.uploads-dir}") String uploadsDir
    ) {
        this.attachmentRepository = attachmentRepository;
        this.messageRepository = messageRepository;
        this.uploadsDir = Path.of(uploadsDir).toAbsolutePath().normalize();
    }

    @Transactional
    public AttachmentDto upload(Long userId, Long messageId, MultipartFile file) {
        if (file.isEmpty()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "File is empty");
        }
        if (file.getSize() > MAX_FILE_SIZE_BYTES) {
            throw new ResponseStatusException(HttpStatus.PAYLOAD_TOO_LARGE, "File exceeds 10 MB limit");
        }

        Message message = messageRepository.findById(messageId)
                .filter(m -> m.getChat().getConnectedAccount().getUser().getId().equals(userId))
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Message not found"));

        String originalName = file.getOriginalFilename() != null
                ? Path.of(file.getOriginalFilename()).getFileName().toString()
                : "file";
        String storedName = UUID.randomUUID() + "_" + originalName.replaceAll("[^a-zA-Z0-9._-]", "_");

        try {
            Files.createDirectories(uploadsDir);
            Path target = uploadsDir.resolve(storedName).normalize();
            if (!target.startsWith(uploadsDir)) {
                throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Invalid file path");
            }
            file.transferTo(target);

            String mimeType = file.getContentType() != null ? file.getContentType() : "application/octet-stream";
            Attachment saved = attachmentRepository.save(new Attachment(
                    message,
                    originalName,
                    mimeType,
                    file.getSize(),
                    target.toString()
            ));
            return AttachmentDto.from(saved);
        } catch (IOException e) {
            throw new IllegalStateException("Failed to store file", e);
        }
    }

    @Transactional(readOnly = true)
    public DownloadFile loadOwnedFile(Long userId, Long attachmentId) {
        Attachment attachment = attachmentRepository.findById(attachmentId)
                .filter(a -> a.getMessage().getChat().getConnectedAccount().getUser().getId().equals(userId))
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Attachment not found"));

        Path path = Path.of(attachment.getStoragePath());
        if (!Files.exists(path)) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "File not found on disk");
        }
        return new DownloadFile(attachment.getFileName(), attachment.getMimeType(), new PathResource(path));
    }

    public record DownloadFile(String fileName, String mimeType, Resource resource) {
    }
}

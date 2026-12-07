package ru.net.messenger.service;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.api.io.TempDir;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.core.io.Resource;
import org.springframework.http.HttpStatus;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.server.ResponseStatusException;
import ru.net.messenger.repo.AttachmentRepository;
import ru.net.messenger.repo.MessageRepository;

import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.*;

@ExtendWith(MockitoExtension.class)
class FileServiceTest {

    @Mock AttachmentRepository attachmentRepository;
    @Mock MessageRepository messageRepository;
    @Mock TransactionTemplate transactionTemplate;

    @TempDir Path tempDir;

    private FileService fileService;

    @BeforeEach
    void setup() {
        fileService = new FileService(attachmentRepository, messageRepository, transactionTemplate, tempDir.toString());
    }

    @Test
    void uploadWithTarget_emptyOrOversizedFile_throwsExpectedStatus() {
        MockMultipartFile empty = new MockMultipartFile("file", "empty.txt", "text/plain", new byte[0]);
        ResponseStatusException emptyEx = assertThrows(ResponseStatusException.class,
                () -> fileService.uploadWithTarget(1L, 1L, empty));
        assertEquals(HttpStatus.BAD_REQUEST, emptyEx.getStatusCode());

        byte[] elevenMb = new byte[11 * 1024 * 1024];
        MockMultipartFile large = new MockMultipartFile("file", "big.bin", "application/octet-stream", elevenMb);
        ResponseStatusException largeEx = assertThrows(ResponseStatusException.class,
                () -> fileService.uploadWithTarget(1L, 1L, large));
        assertEquals(HttpStatus.PAYLOAD_TOO_LARGE, largeEx.getStatusCode());
    }

    @Test
    void saveAvatarBytesAndLoadAvatarResource_validKey_savesInsideUploadsAndLoads() {
        String path = fileService.saveAvatarBytes("tg-chat-1/../../evil", new byte[]{1, 2, 3, 4});

        assertNotNull(path);
        assertTrue(Path.of(path).normalize().startsWith(tempDir.toAbsolutePath().normalize()));

        Resource resource = fileService.loadAvatarResource(path);
        assertTrue(resource.exists());
    }

    @Test
    void loadAvatarResource_pathOutsideUploadsDir_throwsNotFound() throws Exception {
        Path outside = Files.createTempFile("outside-secret", ".txt");
        try {
            ResponseStatusException ex = assertThrows(ResponseStatusException.class,
                    () -> fileService.loadAvatarResource(outside.toString()));
            assertEquals(HttpStatus.NOT_FOUND, ex.getStatusCode());
        } finally {
            Files.deleteIfExists(outside);
        }
    }

    @Test
    void copyAvatarFile_copiesValidFileAndRejectsMissing() throws Exception {
        assertNull(fileService.copyAvatarFile("tg-1", tempDir.resolve("missing.jpg")));

        Path source = Files.write(tempDir.resolve("source.jpg"), new byte[]{10, 20, 30});
        String copied = fileService.copyAvatarFile("tg-1", source);
        assertNotNull(copied);
        assertTrue(Files.isRegularFile(Path.of(copied)));
    }
}

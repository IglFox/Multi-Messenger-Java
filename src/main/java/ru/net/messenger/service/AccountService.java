package ru.net.messenger.service;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.server.ResponseStatusException;
import ru.net.messenger.connector.ConnectorRegistry;
import ru.net.messenger.connector.MessengerConnector;
import ru.net.messenger.domain.ConnectedAccount;
import ru.net.messenger.domain.User;
import ru.net.messenger.domain.enums.AccountStatus;
import ru.net.messenger.domain.enums.ProviderType;
import ru.net.messenger.dto.AccountDto;
import ru.net.messenger.repo.AttachmentRepository;
import ru.net.messenger.repo.ConnectedAccountRepository;
import ru.net.messenger.repo.UserRepository;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Comparator;
import java.util.List;
import java.util.Map;

@Service
public class AccountService {

    private static final Logger log = LoggerFactory.getLogger(AccountService.class);

    private final ConnectedAccountRepository accountRepository;
    private final AttachmentRepository attachmentRepository;
    private final FileService fileService;
    private final UserRepository userRepository;
    private final CryptoService cryptoService;
    private final ObjectMapper objectMapper;
    private final ConnectorRegistry connectorRegistry;
    private final TransactionTemplate transactionTemplate;
    private final Path sessionsRoot;

    public AccountService(
            ConnectedAccountRepository accountRepository,
            AttachmentRepository attachmentRepository,
            FileService fileService,
            UserRepository userRepository,
            CryptoService cryptoService,
            ObjectMapper objectMapper,
            ConnectorRegistry connectorRegistry,
            TransactionTemplate transactionTemplate,
            @Value("${app.telegram.sessions-dir:./tdlib-sessions}") String sessionsDir
    ) {
        this.accountRepository = accountRepository;
        this.attachmentRepository = attachmentRepository;
        this.fileService = fileService;
        this.userRepository = userRepository;
        this.cryptoService = cryptoService;
        this.objectMapper = objectMapper;
        this.connectorRegistry = connectorRegistry;
        this.transactionTemplate = transactionTemplate;
        this.sessionsRoot = Path.of(sessionsDir);
    }

    @Transactional(readOnly = true)
    public List<AccountDto> listUserAccounts(Long userId) {
        return accountRepository.findAllByUserIdOrderByCreatedAtDesc(userId)
                .stream()
                .map(AccountDto::from)
                .toList();
    }

    public AccountDto connectAccount(
            Long userId,
            ProviderType provider,
            String rawIdentifier,
            Map<String, Object> credentialsPayload
    ) {
        MessengerConnector connector = connectorRegistry.getRequired(provider);
        String identifier = rawIdentifier != null ? rawIdentifier.trim() : "";
        if (identifier.isEmpty()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Account identifier is required");
        }
        String encrypted = (credentialsPayload != null && !credentialsPayload.isEmpty() && !connector.requiresSessionDir())
                ? cryptoService.encrypt(toJson(credentialsPayload), aadContext(userId, provider))
                : null;

        ConnectedAccount saved = transactionTemplate.execute(tx -> {
            ensureNotConnected(userId, provider, identifier);
            User user = getUser(userId);
            ConnectedAccount account = new ConnectedAccount(user, provider, identifier);
            account.setEncryptedCredentials(encrypted);
            account.setStatus(connector.initialStatus());
            ConnectedAccount persisted = accountRepository.save(account);
            if (connector.requiresSessionDir()) {
                persisted.setSessionPath(
                        sessionsRoot.resolve("user-" + userId).resolve("acc-" + persisted.getId()).toString()
                );
                persisted = accountRepository.save(persisted);
            }
            return persisted;
        });

        try {
            connector.startSession(JpaActiveAccountProvider.toContext(saved), credentialsPayload);
        } catch (RuntimeException e) {
            try {
                connector.disconnect(saved.getId());
            } catch (Exception disconnectEx) {
                log.warn("Failed to disconnect account {} during rollback: {}", saved.getId(), disconnectEx.getMessage());
            }
            deleteDirectoryQuietly(saved.getSessionPath());
            transactionTemplate.executeWithoutResult(tx -> accountRepository.deleteById(saved.getId()));
            throw e;
        }
        return AccountDto.from(saved);
    }

    public AccountDto submitAuthStep(Long userId, Long accountId, String step, String value) {
        ConnectedAccount account = transactionTemplate.execute(tx -> {
            ConnectedAccount acc = accountRepository.findByIdAndUserId(accountId, userId)
                    .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Account not found"));
            acc.getUser().getId();
            return acc;
        });
        connectorRegistry.getRequired(account.getProvider())
                .submitAuthStep(JpaActiveAccountProvider.toContext(account), step, value);
        return AccountDto.from(account);
    }

    public static String aadContext(Long userId, ProviderType provider) {
        return "user:" + userId + ":" + provider.name();
    }

    private record DeletedAccountInfo(ProviderType provider, String sessionPath, List<String> attachmentPaths) {
    }

    public void deleteAccount(Long userId, Long accountId) {
        DeletedAccountInfo deleted = transactionTemplate.execute(tx -> {
            ConnectedAccount account = accountRepository.findByIdAndUserId(accountId, userId)
                    .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Account not found"));
            List<String> attachmentPaths = attachmentRepository.findStoragePathsByAccountId(accountId);
            DeletedAccountInfo info = new DeletedAccountInfo(account.getProvider(), account.getSessionPath(), attachmentPaths);
            accountRepository.delete(account);
            return info;
        });

        connectorRegistry.find(deleted.provider()).ifPresent(c -> c.disconnect(accountId));
        deleteDirectoryQuietly(deleted.sessionPath());
        fileService.deleteFilesQuietly(deleted.attachmentPaths());
    }

    private void deleteDirectoryQuietly(String dirPath) {
        if (dirPath == null || dirPath.isBlank()) {
            return;
        }
        Path root = Path.of(dirPath);
        if (!Files.exists(root)) {
            return;
        }
        try (var stream = Files.walk(root)) {
            stream.sorted(Comparator.reverseOrder()).forEach(p -> {
                try {
                    Files.deleteIfExists(p);
                } catch (IOException e) {
                    log.warn("Failed to delete session path {}: {}", p, e.getMessage());
                }
            });
        } catch (IOException e) {
            log.warn("Failed to walk session directory {}: {}", root, e.getMessage());
        }
    }

    private void ensureNotConnected(Long userId, ProviderType provider, String identifier) {
        if (accountRepository.existsByUserIdAndProviderAndAccountIdentifier(userId, provider, identifier)) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Account already connected");
        }
    }

    private User getUser(Long userId) {
        return userRepository.findById(userId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "User not found"));
    }

    private String toJson(Object payload) {
        try {
            return objectMapper.writeValueAsString(payload);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("Failed to serialize credentials", e);
        }
    }
}

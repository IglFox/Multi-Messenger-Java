package ru.net.messenger.service;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.server.ResponseStatusException;
import ru.net.messenger.connector.EmailConnector;
import ru.net.messenger.connector.MattermostConnector;
import ru.net.messenger.connector.TelegramConnector;
import ru.net.messenger.domain.ConnectedAccount;
import ru.net.messenger.domain.User;
import ru.net.messenger.domain.enums.AccountStatus;
import ru.net.messenger.domain.enums.ProviderType;
import ru.net.messenger.dto.AccountDto;
import ru.net.messenger.dto.ConnectEmailRequest;
import ru.net.messenger.dto.ConnectMattermostRequest;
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

    private final ConnectedAccountRepository accountRepository;
    private final UserRepository userRepository;
    private final CryptoService cryptoService;
    private final ObjectMapper objectMapper;
    private final TelegramConnector telegramConnector;
    private final MattermostConnector mattermostConnector;
    private final EmailConnector emailConnector;
    private final TransactionTemplate transactionTemplate;
    private final Path sessionsRoot;

    public AccountService(
            ConnectedAccountRepository accountRepository,
            UserRepository userRepository,
            CryptoService cryptoService,
            ObjectMapper objectMapper,
            TelegramConnector telegramConnector,
            MattermostConnector mattermostConnector,
            EmailConnector emailConnector,
            TransactionTemplate transactionTemplate,
            @Value("${app.telegram.sessions-dir:./tdlib-sessions}") String sessionsDir
    ) {
        this.accountRepository = accountRepository;
        this.userRepository = userRepository;
        this.cryptoService = cryptoService;
        this.objectMapper = objectMapper;
        this.telegramConnector = telegramConnector;
        this.mattermostConnector = mattermostConnector;
        this.emailConnector = emailConnector;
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

    public AccountDto connectMattermost(Long userId, ConnectMattermostRequest request) {
        String identifier = request.serverUrl().replaceAll("/+$", "");
        String encrypted = cryptoService.encrypt(
                toJson(Map.of(
                        "serverUrl", identifier,
                        "accessToken", request.accessToken()
                )),
                aadContext(userId, ProviderType.MATTERMOST)
        );

        ConnectedAccount saved = transactionTemplate.execute(tx -> {
            ensureNotConnected(userId, ProviderType.MATTERMOST, identifier);
            User user = getUser(userId);
            ConnectedAccount account = new ConnectedAccount(user, ProviderType.MATTERMOST, identifier);
            account.setEncryptedCredentials(encrypted);
            account.setStatus(AccountStatus.ACTIVE);
            return accountRepository.save(account);
        });

        try {
            mattermostConnector.verifyConnection(saved);
        } catch (RuntimeException e) {
            mattermostConnector.disconnect(saved.getId());
            transactionTemplate.executeWithoutResult(tx -> accountRepository.deleteById(saved.getId()));
            throw e;
        }
        return AccountDto.from(saved);
    }

    public AccountDto connectEmail(Long userId, ConnectEmailRequest request) {
        String encrypted = cryptoService.encrypt(
                toJson(Map.of(
                        "email", request.email(),
                        "imapHost", request.imapHost(),
                        "imapPort", request.imapPort(),
                        "smtpHost", request.smtpHost(),
                        "smtpPort", request.smtpPort(),
                        "appPassword", request.appPassword()
                )),
                aadContext(userId, ProviderType.EMAIL)
        );

        ConnectedAccount saved = transactionTemplate.execute(tx -> {
            ensureNotConnected(userId, ProviderType.EMAIL, request.email());
            User user = getUser(userId);
            ConnectedAccount account = new ConnectedAccount(user, ProviderType.EMAIL, request.email());
            account.setEncryptedCredentials(encrypted);
            account.setStatus(AccountStatus.ACTIVE);
            return accountRepository.save(account);
        });

        try {
            emailConnector.verifyConnection(saved);
        } catch (RuntimeException e) {
            transactionTemplate.executeWithoutResult(tx -> accountRepository.deleteById(saved.getId()));
            throw e;
        }
        return AccountDto.from(saved);
    }

    public static String aadContext(Long userId, ProviderType provider) {
        return "user:" + userId + ":" + provider.name();
    }

    public AccountDto startTelegram(Long userId, String phone) {
        ConnectedAccount account = transactionTemplate.execute(tx -> {
            ensureNotConnected(userId, ProviderType.TELEGRAM, phone);
            User user = getUser(userId);
            ConnectedAccount acc = accountRepository.save(new ConnectedAccount(user, ProviderType.TELEGRAM, phone));
            acc.setSessionPath(sessionsRoot.resolve("user-" + userId).resolve("acc-" + acc.getId()).toString());
            return accountRepository.save(acc);
        });

        // Запускаем TDLib только после коммита транзакции, чтобы фоновые callback-и видели запись в БД
        try {
            telegramConnector.startLogin(account, phone);
        } catch (RuntimeException e) {
            transactionTemplate.executeWithoutResult(tx -> accountRepository.deleteById(account.getId()));
            throw e;
        }
        return AccountDto.from(account);
    }

    @Transactional(readOnly = true)
    public AccountDto submitTelegramCode(Long userId, Long accountId, String code) {
        ConnectedAccount account = getOwnedTelegram(userId, accountId);
        telegramConnector.submitCode(account.getId(), code);
        return AccountDto.from(account);
    }

    @Transactional(readOnly = true)
    public AccountDto submitTelegramPassword(Long userId, Long accountId, String password) {
        ConnectedAccount account = getOwnedTelegram(userId, accountId);
        telegramConnector.submitPassword(account.getId(), password);
        return AccountDto.from(account);
    }

    private record DeletedAccountInfo(ProviderType provider, String sessionPath) {
    }

    public void deleteAccount(Long userId, Long accountId) {
        DeletedAccountInfo deleted = transactionTemplate.execute(tx -> {
            ConnectedAccount account = accountRepository.findByIdAndUserId(accountId, userId)
                    .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Account not found"));
            DeletedAccountInfo info = new DeletedAccountInfo(account.getProvider(), account.getSessionPath());
            accountRepository.delete(account);
            return info;
        });

        if (deleted.provider() == ProviderType.TELEGRAM) {
            telegramConnector.disconnect(accountId);
        } else if (deleted.provider() == ProviderType.MATTERMOST) {
            mattermostConnector.disconnect(accountId);
        }
        deleteDirectoryQuietly(deleted.sessionPath());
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
                } catch (IOException ignored) {
                }
            });
        } catch (IOException ignored) {
        }
    }

    private ConnectedAccount getOwnedTelegram(Long userId, Long accountId) {
        ConnectedAccount account = accountRepository.findByIdAndUserId(accountId, userId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Account not found"));
        if (account.getProvider() != ProviderType.TELEGRAM) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Account is not Telegram");
        }
        return account;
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

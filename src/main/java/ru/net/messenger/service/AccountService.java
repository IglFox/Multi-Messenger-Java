package ru.net.messenger.service;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;
import ru.net.messenger.domain.ConnectedAccount;
import ru.net.messenger.domain.User;
import ru.net.messenger.domain.enums.AccountStatus;
import ru.net.messenger.domain.enums.ProviderType;
import ru.net.messenger.dto.AccountDto;
import ru.net.messenger.dto.ConnectEmailRequest;
import ru.net.messenger.dto.ConnectMattermostRequest;
import ru.net.messenger.repo.ConnectedAccountRepository;
import ru.net.messenger.repo.UserRepository;

import java.util.List;
import java.util.Map;

@Service
public class AccountService {

    private final ConnectedAccountRepository accountRepository;
    private final UserRepository userRepository;
    private final CryptoService cryptoService;
    private final ObjectMapper objectMapper;

    public AccountService(
            ConnectedAccountRepository accountRepository,
            UserRepository userRepository,
            CryptoService cryptoService,
            ObjectMapper objectMapper
    ) {
        this.accountRepository = accountRepository;
        this.userRepository = userRepository;
        this.cryptoService = cryptoService;
        this.objectMapper = objectMapper;
    }

    @Transactional(readOnly = true)
    public List<AccountDto> listUserAccounts(Long userId) {
        return accountRepository.findAllByUserIdOrderByCreatedAtDesc(userId)
                .stream()
                .map(AccountDto::from)
                .toList();
    }

    @Transactional
    public AccountDto connectMattermost(Long userId, ConnectMattermostRequest request) {
        String identifier = request.serverUrl().replaceAll("/+$", "");
        ensureNotConnected(userId, ProviderType.MATTERMOST, identifier);

        User user = getUser(userId);
        ConnectedAccount account = new ConnectedAccount(user, ProviderType.MATTERMOST, identifier);
        account.setEncryptedCredentials(cryptoService.encrypt(
                toJson(Map.of(
                        "serverUrl", identifier,
                        "accessToken", request.accessToken()
                )),
                aadContext(userId, ProviderType.MATTERMOST)
        ));
        account.setStatus(AccountStatus.ACTIVE);

        return AccountDto.from(accountRepository.save(account));
    }

    @Transactional
    public AccountDto connectEmail(Long userId, ConnectEmailRequest request) {
        ensureNotConnected(userId, ProviderType.EMAIL, request.email());

        User user = getUser(userId);
        ConnectedAccount account = new ConnectedAccount(user, ProviderType.EMAIL, request.email());
        account.setEncryptedCredentials(cryptoService.encrypt(
                toJson(Map.of(
                        "email", request.email(),
                        "imapHost", request.imapHost(),
                        "imapPort", request.imapPort(),
                        "smtpHost", request.smtpHost(),
                        "smtpPort", request.smtpPort(),
                        "appPassword", request.appPassword()
                )),
                aadContext(userId, ProviderType.EMAIL)
        ));
        account.setStatus(AccountStatus.ACTIVE);

        return AccountDto.from(accountRepository.save(account));
    }

    public static String aadContext(Long userId, ProviderType provider) {
        return "user:" + userId + ":" + provider.name();
    }

    @Transactional
    public void deleteAccount(Long userId, Long accountId) {
        ConnectedAccount account = accountRepository.findByIdAndUserId(accountId, userId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Account not found"));
        accountRepository.delete(account);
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

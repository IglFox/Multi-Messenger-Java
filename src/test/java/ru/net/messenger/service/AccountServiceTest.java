package ru.net.messenger.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.http.HttpStatus;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.transaction.support.TransactionCallback;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.server.ResponseStatusException;
import ru.net.messenger.connector.ConnectorCapabilities;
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

import java.nio.file.Path;
import java.util.Map;
import java.util.Optional;
import java.util.function.Consumer;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class AccountServiceTest {

    @Mock ConnectedAccountRepository accountRepository;
    @Mock AttachmentRepository attachmentRepository;
    @Mock FileService fileService;
    @Mock UserRepository userRepository;
    @Mock CryptoService cryptoService;
    @Mock ConnectorRegistry connectorRegistry;
    @Mock TransactionTemplate transactionTemplate;
    @Mock MessengerConnector connector;

    private AccountService accountService;
    private User user;

    @BeforeEach
    void setup() {
        accountService = new AccountService(
                accountRepository,
                attachmentRepository,
                fileService,
                userRepository,
                cryptoService,
                new ObjectMapper(),
                connectorRegistry,
                transactionTemplate
        );
        user = new User("alice", "alice@example.com", "hash");
        ReflectionTestUtils.setField(user, "id", 1L);

        lenient().when(transactionTemplate.execute(any()))
                .thenAnswer(inv -> ((TransactionCallback<?>) inv.getArgument(0)).doInTransaction(null));
        lenient().doAnswer(inv -> {
            Consumer<?> cb = inv.getArgument(0);
            cb.accept(null);
            return null;
        }).when(transactionTemplate).executeWithoutResult(any());
    }

    @Test
    void connectAccount_mattermost_encryptsCredentialsWithUserAadAndStartsSession() {
        when(connectorRegistry.getRequired(ProviderType.MATTERMOST)).thenReturn(connector);
        when(connector.capabilities()).thenReturn(ConnectorCapabilities.pollingDefault());
        when(connector.initialStatus()).thenReturn(AccountStatus.ACTIVE);
        when(cryptoService.encrypt(anyString(), eq("user:1:MATTERMOST"))).thenReturn("v1:cipher");
        when(accountRepository.existsByUserIdAndProviderAndAccountIdentifier(1L, ProviderType.MATTERMOST, "mm-user"))
                .thenReturn(false);
        when(userRepository.findById(1L)).thenReturn(Optional.of(user));
        when(accountRepository.save(any(ConnectedAccount.class))).thenAnswer(inv -> {
            ConnectedAccount acc = inv.getArgument(0);
            ReflectionTestUtils.setField(acc, "id", 42L);
            return acc;
        });

        AccountDto dto = accountService.connectAccount(
                1L,
                ProviderType.MATTERMOST,
                " mm-user ",
                Map.of("serverUrl", "https://mm.example.com", "token", "pat-123")
        );

        assertEquals(42L, dto.id());
        assertEquals("mm-user", dto.accountIdentifier());
        verify(cryptoService).encrypt(contains("pat-123"), eq("user:1:MATTERMOST"));
        verify(connector).startSession(any(ru.net.messenger.connector.model.ConnectorAccountContext.class), anyMap());
    }

    @Test
    void connectAccount_telegram_setsSessionPathWithoutEncryptingCredentials() {
        when(connectorRegistry.getRequired(ProviderType.TELEGRAM)).thenReturn(connector);
        when(connector.capabilities()).thenReturn(new ConnectorCapabilities(true, false, false, true));
        when(connector.prepareSessionPath(1L, 8L)).thenReturn(Path.of("user-1", "acc-8").toString());
        when(connector.initialStatus()).thenReturn(AccountStatus.PENDING);
        when(accountRepository.existsByUserIdAndProviderAndAccountIdentifier(1L, ProviderType.TELEGRAM, "+79990001122"))
                .thenReturn(false);
        when(userRepository.findById(1L)).thenReturn(Optional.of(user));
        when(accountRepository.save(any(ConnectedAccount.class))).thenAnswer(inv -> {
            ConnectedAccount acc = inv.getArgument(0);
            if (acc.getId() == null) {
                ReflectionTestUtils.setField(acc, "id", 8L);
            }
            return acc;
        });

        AccountDto dto = accountService.connectAccount(
                1L,
                ProviderType.TELEGRAM,
                "+79990001122",
                Map.of("phone", "+79990001122")
        );

        assertEquals(8L, dto.id());
        assertEquals(AccountStatus.PENDING, dto.status());
        verify(cryptoService, never()).encrypt(anyString(), anyString());
        verify(accountRepository, times(2)).save(argThat(acc ->
                acc.getSessionPath() == null || acc.getSessionPath().endsWith(Path.of("user-1", "acc-8").toString())
        ));
    }

    @Test
    void connectAccount_blankIdentifier_throwsBadRequest() {
        when(connectorRegistry.getRequired(ProviderType.TELEGRAM)).thenReturn(connector);

        ResponseStatusException ex = assertThrows(ResponseStatusException.class,
                () -> accountService.connectAccount(1L, ProviderType.TELEGRAM, "   ", Map.of()));
        assertEquals(HttpStatus.BAD_REQUEST, ex.getStatusCode());
        verifyNoInteractions(accountRepository);
    }

    @Test
    void connectAccount_startSessionFails_rollsBackSavedAccount() {
        when(connectorRegistry.getRequired(ProviderType.MATTERMOST)).thenReturn(connector);
        when(connector.capabilities()).thenReturn(ConnectorCapabilities.pollingDefault());
        when(connector.initialStatus()).thenReturn(AccountStatus.ACTIVE);
        when(userRepository.findById(1L)).thenReturn(Optional.of(user));
        when(accountRepository.save(any(ConnectedAccount.class))).thenAnswer(inv -> {
            ConnectedAccount acc = inv.getArgument(0);
            ReflectionTestUtils.setField(acc, "id", 99L);
            return acc;
        });
        doThrow(new ResponseStatusException(HttpStatus.BAD_GATEWAY, "Unreachable"))
                .when(connector).startSession(any(), any());

        assertThrows(ResponseStatusException.class,
                () -> accountService.connectAccount(1L, ProviderType.MATTERMOST, "mm", Map.of()));
        verify(accountRepository).deleteById(99L);
    }
}

package ru.net.messenger.web;

import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import ru.net.messenger.dto.AccountDto;
import ru.net.messenger.dto.ConnectEmailRequest;
import ru.net.messenger.dto.ConnectMattermostRequest;
import ru.net.messenger.dto.StartTelegramRequest;
import ru.net.messenger.dto.TelegramCodeRequest;
import ru.net.messenger.dto.TelegramPasswordRequest;
import ru.net.messenger.service.AccountService;
import ru.net.messenger.service.ChatService;

import java.util.List;

@RestController
@RequestMapping("/api/accounts")
public class AccountController {

    private final AccountService accountService;
    private final ChatService chatService;

    public AccountController(AccountService accountService, ChatService chatService) {
        this.accountService = accountService;
        this.chatService = chatService;
    }

    @GetMapping
    public List<AccountDto> list(@AuthenticationPrincipal Long userId) {
        return accountService.listUserAccounts(userId);
    }

    @PostMapping("/telegram/start")
    @ResponseStatus(HttpStatus.CREATED)
    public AccountDto startTelegram(
            @AuthenticationPrincipal Long userId,
            @Valid @RequestBody StartTelegramRequest request
    ) {
        return accountService.startTelegram(userId, request.phone());
    }

    @PostMapping("/telegram/{id}/code")
    public AccountDto submitTelegramCode(
            @AuthenticationPrincipal Long userId,
            @PathVariable Long id,
            @Valid @RequestBody TelegramCodeRequest request
    ) {
        return accountService.submitTelegramCode(userId, id, request.code());
    }

    @PostMapping("/telegram/{id}/password")
    public AccountDto submitTelegramPassword(
            @AuthenticationPrincipal Long userId,
            @PathVariable Long id,
            @Valid @RequestBody TelegramPasswordRequest request
    ) {
        return accountService.submitTelegramPassword(userId, id, request.password());
    }

    @PostMapping("/mattermost")
    @ResponseStatus(HttpStatus.CREATED)
    public AccountDto connectMattermost(
            @AuthenticationPrincipal Long userId,
            @Valid @RequestBody ConnectMattermostRequest request
    ) {
        return accountService.connectMattermost(userId, request);
    }

    @PostMapping("/email")
    @ResponseStatus(HttpStatus.CREATED)
    public AccountDto connectEmail(
            @AuthenticationPrincipal Long userId,
            @Valid @RequestBody ConnectEmailRequest request
    ) {
        return accountService.connectEmail(userId, request);
    }

    @PostMapping("/{id}/sync")
    public void syncChats(@AuthenticationPrincipal Long userId, @PathVariable Long id) {
        chatService.syncAccountChats(userId, id);
    }

    @DeleteMapping("/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void delete(@AuthenticationPrincipal Long userId, @PathVariable Long id) {
        accountService.deleteAccount(userId, id);
    }
}

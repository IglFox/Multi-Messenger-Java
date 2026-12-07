package ru.net.messenger.web;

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
import ru.net.messenger.domain.enums.ProviderType;
import ru.net.messenger.dto.AccountDto;
import ru.net.messenger.service.AccountService;
import ru.net.messenger.service.ChatService;

import java.util.List;
import java.util.Map;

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

    @PostMapping("/{provider}/connect")
    @ResponseStatus(HttpStatus.CREATED)
    public AccountDto connect(
            @AuthenticationPrincipal Long userId,
            @PathVariable ProviderType provider,
            @RequestBody Map<String, Object> payload
    ) {
        String identifier = payload != null && payload.get("identifier") != null
                ? String.valueOf(payload.get("identifier"))
                : "";
        return accountService.connectAccount(userId, provider, identifier, payload);
    }

    @PostMapping("/{id}/auth-step")
    public AccountDto submitAuthStep(
            @AuthenticationPrincipal Long userId,
            @PathVariable Long id,
            @RequestBody Map<String, String> payload
    ) {
        String step = payload != null ? payload.get("step") : null;
        String value = payload != null ? payload.get("value") : null;
        return accountService.submitAuthStep(userId, id, step, value);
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

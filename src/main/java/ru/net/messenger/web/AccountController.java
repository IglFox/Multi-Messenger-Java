package ru.net.messenger.web;

import org.springframework.http.HttpStatus;
import org.springframework.messaging.handler.annotation.MessageMapping;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;
import ru.net.messenger.domain.enums.PresenceMode;
import ru.net.messenger.domain.enums.PresenceStatus;
import ru.net.messenger.domain.enums.ProviderType;
import ru.net.messenger.dto.AccountDto;
import ru.net.messenger.service.AccountService;
import ru.net.messenger.service.ChatService;
import ru.net.messenger.service.SelfPresenceService;
import ru.net.messenger.service.SelfPresenceService.BrowserActivityState;

import java.security.Principal;
import java.util.List;
import java.util.Map;

@RestController
@RequestMapping("/api/accounts")
public class AccountController {

    private final AccountService accountService;
    private final ChatService chatService;
    private final SelfPresenceService selfPresenceService;

    public AccountController(
            AccountService accountService,
            ChatService chatService,
            SelfPresenceService selfPresenceService
    ) {
        this.accountService = accountService;
        this.chatService = chatService;
        this.selfPresenceService = selfPresenceService;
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

    @PostMapping("/presence")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void reportActivity(
            @AuthenticationPrincipal Long userId,
            @RequestBody Map<String, String> payload
    ) {
        BrowserActivityState state = parseActivityState(payload != null ? payload.get("state") : null);
        selfPresenceService.reportBrowserActivity(userId, state);
    }

    @MessageMapping("/presence")
    public void reportActivityStomp(Principal principal, Map<String, String> payload) {
        if (principal == null || principal.getName() == null) {
            return;
        }
        try {
            Long userId = Long.parseLong(principal.getName());
            BrowserActivityState state = parseActivityState(payload != null ? payload.get("state") : null);
            selfPresenceService.reportBrowserActivity(userId, state);
        } catch (NumberFormatException ignored) {
        }
    }

    @PutMapping("/{id}/presence")
    public AccountDto updateAccountPresence(
            @AuthenticationPrincipal Long userId,
            @PathVariable Long id,
            @RequestBody Map<String, String> payload
    ) {
        String modeRaw = payload != null ? payload.get("presenceMode") : null;
        String statusRaw = payload != null ? payload.get("status") : null;
        PresenceMode mode;
        try {
            mode = PresenceMode.valueOf(modeRaw != null ? modeRaw.trim().toUpperCase() : "");
        } catch (IllegalArgumentException e) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Invalid presenceMode");
        }
        PresenceStatus status = null;
        if (statusRaw != null && !statusRaw.isBlank()) {
            try {
                status = PresenceStatus.valueOf(statusRaw.trim().toUpperCase());
            } catch (IllegalArgumentException e) {
                throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Invalid status");
            }
        }
        return selfPresenceService.updateAccountPresence(userId, id, mode, status);
    }

    private BrowserActivityState parseActivityState(String raw) {
        if (raw == null || raw.isBlank()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "state is required");
        }
        try {
            return BrowserActivityState.valueOf(raw.trim().toUpperCase());
        } catch (IllegalArgumentException e) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Invalid activity state");
        }
    }

    @DeleteMapping("/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void delete(@AuthenticationPrincipal Long userId, @PathVariable Long id) {
        accountService.deleteAccount(userId, id);
    }
}

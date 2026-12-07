package ru.net.messenger.repo;

import org.springframework.data.jpa.repository.JpaRepository;
import ru.net.messenger.domain.ChatMember;

import java.util.Optional;

public interface ChatMemberRepository extends JpaRepository<ChatMember, Long> {

    Optional<ChatMember> findByChatIdAndExternalUserId(Long chatId, String externalUserId);

    Optional<ChatMember> findByIdAndChatConnectedAccountUserId(Long id, Long userId);
}

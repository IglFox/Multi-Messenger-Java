package ru.net.messenger.repo;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import ru.net.messenger.domain.Attachment;

import java.util.List;

public interface AttachmentRepository extends JpaRepository<Attachment, Long> {

    List<Attachment> findAllByMessageIdIn(List<Long> messageIds);

    void deleteAllByMessageIdIn(List<Long> messageIds);

    @Query("""
            SELECT a.storagePath FROM Attachment a
            WHERE a.message.chat.connectedAccount.id = :accountId
            """)
    List<String> findStoragePathsByAccountId(@Param("accountId") Long accountId);
}

package ru.net.messenger.repo;

import org.springframework.data.jpa.repository.JpaRepository;
import ru.net.messenger.domain.Attachment;

import java.util.List;

public interface AttachmentRepository extends JpaRepository<Attachment, Long> {

    List<Attachment> findAllByMessageIdIn(List<Long> messageIds);
}

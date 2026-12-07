package ru.net.messenger.service;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.transaction.support.TransactionCallback;
import org.springframework.transaction.support.TransactionTemplate;
import ru.net.messenger.connector.ConnectorRegistry;
import ru.net.messenger.repo.AttachmentRepository;
import ru.net.messenger.repo.MessageRepository;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.lenient;

@ExtendWith(MockitoExtension.class)
class MessageServiceTest {

    @Mock MessageRepository messageRepository;
    @Mock AttachmentRepository attachmentRepository;
    @Mock ChatService chatService;
    @Mock ConnectorRegistry connectorRegistry;
    @Mock RealtimeEventService realtimeEventService;
    @Mock TransactionTemplate transactionTemplate;

    @InjectMocks MessageService service;

    @BeforeEach
    void runCallbacksInline() {
        lenient().when(transactionTemplate.execute(any()))
                .thenAnswer(inv -> ((TransactionCallback<?>) inv.getArgument(0)).doInTransaction(null));
    }
}
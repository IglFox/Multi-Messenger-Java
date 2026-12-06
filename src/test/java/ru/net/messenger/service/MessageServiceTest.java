package ru.net.messenger.service;

import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.transaction.support.TransactionTemplate;
import ru.net.messenger.connector.ConnectorRegistry;
import ru.net.messenger.repo.AttachmentRepository;
import ru.net.messenger.repo.MessageRepository;

@ExtendWith(MockitoExtension.class)
class MessageServiceTest {
    @Mock MessageRepository messageRepository;
    @Mock AttachmentRepository attachmentRepository;
    @Mock ChatService chatService;
    @Mock ConnectorRegistry connectorRegistry;
    @Mock RealtimeEventService realtimeEventService;
    @Mock TransactionTemplate transactionTemplate;

    // @Mock <тип коннектора, который возвращает getRequired> connector;

    @InjectMocks MessageService messageService;
}
package ru.net.messenger.service;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.transaction.support.TransactionCallback;
import org.springframework.transaction.support.TransactionTemplate;
import ru.net.messenger.connector.ConnectorRegistry;
import ru.net.messenger.dto.MessageDto;
import ru.net.messenger.repo.AttachmentRepository;
import ru.net.messenger.repo.MessageRepository;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class MessageServiceTest {

    @Mock MessageRepository messageRepository;
    @Mock AttachmentRepository attachmentRepository;
    @Mock ChatService chatService;
    @Mock ConnectorRegistry connectorRegistry;
    @Mock RealtimeEventService realtimeEventService;
    @Mock TransactionTemplate transactionTemplate;

    @InjectMocks MessageService messageService;

    @BeforeEach
    void runCallbacksInline() {
        lenient().when(transactionTemplate.execute(any()))
                .thenAnswer(inv -> ((TransactionCallback<?>) inv.getArgument(0)).doInTransaction(null));
    }


    @ParameterizedTest
    @NullSource
    @ValueSource(strings = {"", "   ", " \t ", " \n\n "})
    void search_blankQuery_returnEmptyList(String query) {
        Long userId = 123L;

        List<MessageDto> result = messageService.search(userId, query);

        assertTrue(result.isEmpty());
        verifyNoInteractions(messageRepository);
    }

//    @Test
//    void search_validData_returnValidList() {
//        when(messageRepository.searchByUserId(...))
//    }


//    @Transactional(readOnly = true)
//    public List<MessageDto> search(Long userId, String query) {
//        if (query == null || query.isBlank()) {
//            return List.of();
//        }
//        List<Message> messages = messageRepository.searchByUserId(userId, query.trim(), PageRequest.of(0, 50));
//        return toMessageDtos(messages);
//    }
}
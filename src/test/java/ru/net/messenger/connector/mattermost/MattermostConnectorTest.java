package ru.net.messenger.connector.mattermost;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.messaging.simp.user.SimpUserRegistry;
import ru.net.messenger.connector.event.ConnectorEvent;
import ru.net.messenger.connector.event.ConnectorEventSink;
import ru.net.messenger.connector.model.ConnectorAccountContext;
import ru.net.messenger.connector.model.HistoryPageResult;
import ru.net.messenger.connector.model.LoadHistoryCommand;
import ru.net.messenger.domain.enums.MessageDirection;
import ru.net.messenger.domain.enums.ProviderType;
import ru.net.messenger.service.CryptoService;
import ru.net.messenger.service.FileService;

import java.net.http.HttpClient;
import java.net.http.HttpHeaders;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ScheduledExecutorService;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class MattermostConnectorTest {

    @Mock CryptoService cryptoService;
    @Mock ConnectorEventSink eventSink;
    @Mock FileService fileService;
    @Mock ObjectProvider<SimpUserRegistry> simpUserRegistryProvider;
    @Mock HttpClient httpClient;
    @Mock ScheduledExecutorService statusPoller;

    private final ObjectMapper objectMapper = new ObjectMapper();
    private MattermostConnector connector;
    private ConnectorAccountContext account;

    @BeforeEach
    void setUp() {
        connector = new MattermostConnector(
                cryptoService,
                objectMapper,
                eventSink,
                fileService,
                simpUserRegistryProvider,
                new MattermostMapper(),
                httpClient,
                statusPoller
        );
        account = new ConnectorAccountContext(
                10L, 1L, ProviderType.MATTERMOST, "MM", "enc", null, null);
        when(cryptoService.decrypt(eq("enc"), eq("user:1:MATTERMOST")))
                .thenReturn("{\"serverUrl\":\"https://93.184.216.34\",\"accessToken\":\"tok\"}");
    }

    @Test
    @SuppressWarnings("unchecked")
    void sendMessagePostsPayloadAndResolvesRootId() throws Exception {
        HttpResponse<String> parentPostResp = mock(HttpResponse.class);
        when(parentPostResp.statusCode()).thenReturn(200);
        when(parentPostResp.body()).thenReturn("{\"id\":\"p2\",\"type\":\"\",\"root_id\":\"p1\"}");

        HttpResponse<String> createdResp = mock(HttpResponse.class);
        when(createdResp.statusCode()).thenReturn(201);
        when(createdResp.body()).thenReturn("{\"id\":\"p3\"}");

        when(httpClient.send(any(HttpRequest.class), any(HttpResponse.BodyHandler.class)))
                .thenReturn(parentPostResp, createdResp);

        String createdId = connector.sendMessage(account, "ch1", null, "Hello", "p2");

        assertEquals("p3", createdId);
        verify(httpClient, times(2)).send(any(HttpRequest.class), any(HttpResponse.BodyHandler.class));
    }

    @Test
    @SuppressWarnings("unchecked")
    void loadHistoryBeforeHandlesRateLimit429() throws Exception {
        HttpResponse<String> meResp = mock(HttpResponse.class);
        when(meResp.statusCode()).thenReturn(200);
        when(meResp.body()).thenReturn("{\"id\":\"me1\"}");

        HttpResponse<String> rateLimitResp = mock(HttpResponse.class);
        when(rateLimitResp.statusCode()).thenReturn(429);
        when(rateLimitResp.headers()).thenReturn(HttpHeaders.of(Map.of("Retry-After", List.of("30")), (a, b) -> true));

        when(httpClient.send(any(HttpRequest.class), any(HttpResponse.BodyHandler.class)))
                .thenReturn(meResp, rateLimitResp);

        HistoryPageResult res = connector.loadHistoryBefore(account, new LoadHistoryCommand("ch1", "cur1", 20));

        assertEquals(HistoryPageResult.Status.RATE_LIMITED, res.status());
        assertNotNull(res.rateLimitUntil());
        verify(eventSink).publish(any(ConnectorEvent.AccountRateLimitedEvent.class));
    }

    @Test
    @SuppressWarnings("unchecked")
    void loadHistoryBeforeMapsPostsInOrder() throws Exception {
        HttpResponse<String> meResp = mock(HttpResponse.class);
        when(meResp.statusCode()).thenReturn(200);
        when(meResp.body()).thenReturn("{\"id\":\"me1\"}");

        HttpResponse<String> postsResp = mock(HttpResponse.class);
        when(postsResp.statusCode()).thenReturn(200);
        when(postsResp.body()).thenReturn("""
                {
                  "order": ["p1"],
                  "posts": {
                    "p1": {
                      "id": "p1",
                      "user_id": "u2",
                      "message": "Hi there",
                      "create_at": 1700000000000,
                      "root_id": "",
                      "type": ""
                    }
                  }
                }
                """);

        HttpResponse<String> userResp = mock(HttpResponse.class);
        when(userResp.statusCode()).thenReturn(200);
        when(userResp.body()).thenReturn("{\"id\":\"u2\",\"username\":\"bob\"}");

        HttpResponse<byte[]> avatarResp = mock(HttpResponse.class);
        when(avatarResp.statusCode()).thenReturn(404);

        when(httpClient.send(any(HttpRequest.class), any(HttpResponse.BodyHandler.class)))
                .thenAnswer(inv -> {
                    HttpRequest req = inv.getArgument(0);
                    String path = req.uri().getPath();
                    if (path.endsWith("/users/me")) return meResp;
                    if (path.contains("/posts")) return postsResp;
                    if (path.endsWith("/users/u2")) return userResp;
                    if (path.endsWith("/image")) return avatarResp;
                    throw new IllegalStateException("Unexpected path: " + path);
                });

        HistoryPageResult res = connector.loadHistoryBefore(account, new LoadHistoryCommand("ch1", null, 10));

        assertEquals(HistoryPageResult.Status.SUCCESS, res.status());
        assertEquals(1, res.messages().size());
        assertEquals("Hi there", res.messages().get(0).body());
        assertEquals("bob", res.messages().get(0).senderName());
        assertEquals(MessageDirection.INCOMING, res.messages().get(0).direction());
        assertEquals("p1", res.nextCursor());
    }
}

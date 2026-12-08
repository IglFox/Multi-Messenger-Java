package ru.net.messenger.connector.mattermost;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import ru.net.messenger.connector.model.ExternalChatDto;
import ru.net.messenger.connector.model.ExternalMessageDto;
import ru.net.messenger.domain.enums.ChatType;
import ru.net.messenger.domain.enums.MessageDirection;
import ru.net.messenger.domain.enums.PresenceStatus;

import static org.junit.jupiter.api.Assertions.*;

class MattermostMapperTest {

    private final MattermostMapper mapper = new MattermostMapper();
    private final ObjectMapper objectMapper = new ObjectMapper();

    @Test
    void extractDmPeerIdFindsOtherParticipant() {
        assertEquals("u2", mapper.extractDmPeerId("u1__u2", "u1"));
        assertEquals("u1", mapper.extractDmPeerId("u1__u2", "u2"));
        assertNull(mapper.extractDmPeerId("town-square", "u1"));
        assertNull(mapper.extractDmPeerId("u1__u2", null));
    }

    @Test
    void mapStatusCoversKnownAndUnknownValues() {
        assertEquals(PresenceStatus.ONLINE, mapper.mapStatus("online"));
        assertEquals(PresenceStatus.AWAY, mapper.mapStatus("AWAY"));
        assertEquals(PresenceStatus.DND, mapper.mapStatus("dnd"));
        assertEquals(PresenceStatus.OFFLINE, mapper.mapStatus("offline"));
        assertEquals(PresenceStatus.UNKNOWN, mapper.mapStatus("weird"));
        assertEquals(PresenceStatus.UNKNOWN, mapper.mapStatus(null));
    }

    @Test
    void resolveUserDisplayNamePrefersNicknameThenFullNameThenUsername() throws Exception {
        assertEquals("Nick", mapper.resolveUserDisplayName(
                objectMapper.readTree("{\"nickname\":\"Nick\",\"first_name\":\"A\",\"last_name\":\"B\",\"username\":\"ab\"}")));
        assertEquals("Alice Smith", mapper.resolveUserDisplayName(
                objectMapper.readTree("{\"nickname\":\"\",\"first_name\":\"Alice\",\"last_name\":\"Smith\",\"username\":\"asmith\"}")));
        assertEquals("asmith", mapper.resolveUserDisplayName(
                objectMapper.readTree("{\"username\":\"asmith\"}")));
    }

    @Test
    void toExternalChatAndMessageMapFieldsCorrectly() throws Exception {
        var ch = objectMapper.readTree("{\"id\":\"ch1\",\"type\":\"D\",\"last_post_at\":1700000000000}");
        ExternalChatDto chatDto = mapper.toExternalChat(ch, "Alice", "/avatars/a.png", PresenceStatus.ONLINE);
        assertEquals("ch1", chatDto.externalChatId());
        assertEquals(ChatType.PRIVATE, chatDto.type());
        assertEquals("Alice", chatDto.title());
        assertEquals(PresenceStatus.ONLINE, chatDto.presenceStatus());

        var post = objectMapper.readTree(
                "{\"id\":\"p2\",\"user_id\":\"u1\",\"message\":\"Reply\",\"create_at\":1700000005000,\"root_id\":\"p1\"}");
        ExternalMessageDto msgDto = mapper.toExternalMessage(post, "u1", "Me", null, "Parent");
        assertEquals("p2", msgDto.externalMessageId());
        assertEquals(MessageDirection.OUTGOING, msgDto.direction());
        assertEquals("p1", msgDto.replyToExternalId());
        assertEquals("p1", msgDto.threadRootExternalId());
        assertEquals("Parent", msgDto.replyPreview());
    }
}

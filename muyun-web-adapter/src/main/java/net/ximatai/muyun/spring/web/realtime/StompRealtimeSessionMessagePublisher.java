package net.ximatai.muyun.spring.web.realtime;

import net.ximatai.muyun.spring.common.util.Preconditions;
import org.springframework.messaging.simp.SimpMessageHeaderAccessor;
import org.springframework.messaging.simp.SimpMessageType;
import org.springframework.messaging.simp.SimpMessagingTemplate;

import java.util.Objects;

public class StompRealtimeSessionMessagePublisher implements RealtimeSessionMessagePublisher {
    private final SimpMessagingTemplate messaging;

    public StompRealtimeSessionMessagePublisher(SimpMessagingTemplate messaging) {
        this.messaging = Objects.requireNonNull(messaging, "messaging");
    }

    @Override
    public void sendToSession(String webSocketSessionId, RealtimeQueue queue, Object payload) {
        String sessionId = Preconditions.requireText(webSocketSessionId, "webSocketSessionId");
        var headers = SimpMessageHeaderAccessor.create(SimpMessageType.MESSAGE);
        headers.setSessionId(sessionId);
        headers.setLeaveMutable(true);
        // Matching the destination recipient to simpSessionId pins Spring resolution to the connection.
        messaging.convertAndSendToUser(sessionId, queue.destination(), payload, headers.getMessageHeaders());
    }
}

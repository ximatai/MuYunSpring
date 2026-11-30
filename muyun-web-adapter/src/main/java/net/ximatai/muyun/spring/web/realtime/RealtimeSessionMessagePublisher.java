package net.ximatai.muyun.spring.web.realtime;

/** Sends to one WebSocket connection on a private user queue. */
@FunctionalInterface
public interface RealtimeSessionMessagePublisher {
    void sendToSession(String webSocketSessionId, RealtimeQueue queue, Object payload);
}

package vehicle.ridewise.websocket; // Package declaration

import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.stereotype.Component;
import org.springframework.web.socket.CloseStatus;
import org.springframework.web.socket.TextMessage;
import org.springframework.web.socket.WebSocketSession;
import org.springframework.web.socket.handler.TextWebSocketHandler;
import vehicle.ridewise.config.SessionHandshakeInterceptor;
import vehicle.ridewise.config.UserStatusCache;
import vehicle.ridewise.dto.LiveLocationResponse;
import vehicle.ridewise.dto.UserLocationMessage;
import vehicle.ridewise.exception.ApiException;
import vehicle.ridewise.service.UserLocationService;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

// ============================================================
// RideLocationSocketHandler — the live group-ride WebSocket
//
// ENDPOINT: /ws/rides  (handshake authenticated by SessionHandshakeInterceptor)
//
// MESSAGE PROTOCOL (JSON both ways):
//   client → { "type": "subscribe",   "rideId": 12 }
//   client → { "type": "unsubscribe" }
//   client → { "type": "location", "rideId": 12, "lat": .., "lng": .., "accuracy": .. }
//   client → { "type": "stop",     "rideId": 12 }   (rider stopped sharing)
//   client → { "type": "ping" }                     (keeps the line open)
//
//   server → { "type": "connected",  "userId": .. }
//   server → { "type": "subscribed", "rideId": .. }
//   server → { "type": "pong" }
//   server → { "type": "snapshot",   "rideId": .., "locations": [ ... ] }
//   server → { "type": "location",   "location": { ... } }
//   server → { "type": "location-cleared", "rideId": .., "userId": .. }
//   server → { "type": "participants-changed", "rideId": .. }   (someone joined / left)
//   server → { "type": "ride-ended", "rideId": .., "status": .., "endedBy": .. }
//   server → { "type": "error",      "message": ".." }
//
// SECURITY: the sender's id always comes from the handshake session, never
// from the message body. Subscribing and publishing both run through
// UserLocationService, which re-verifies the user belongs to the ride.
//
// All sends go through the broadcaster's per-session wrapper (see
// RideLocationBroadcaster), so replies and broadcasts never interleave.
// ============================================================
@Component
public class RideLocationSocketHandler extends TextWebSocketHandler {

    private static final int MAX_MESSAGES_PER_SECOND = 8;
    private static final int MAX_SUBSCRIBES_PER_MINUTE = 40;

    private final ObjectMapper objectMapper;
    private final UserLocationService userLocationService;
    private final RideLocationBroadcaster broadcaster;
    private final UserStatusCache userStatusCache;

    public RideLocationSocketHandler(ObjectMapper objectMapper,
                                     UserLocationService userLocationService,
                                     RideLocationBroadcaster broadcaster,
                                     UserStatusCache userStatusCache) {
        this.objectMapper = objectMapper;
        this.userLocationService = userLocationService;
        this.broadcaster = broadcaster;
        this.userStatusCache = userStatusCache;
    }

    @Override
    public void afterConnectionEstablished(WebSocketSession session) throws Exception {
        Long userId = userIdOf(session);
        if (userId == null) {
            session.close(CloseStatus.NOT_ACCEPTABLE.withReason("Not authenticated"));
            return;
        }
        if (!broadcaster.register(session, userId)) {
            session.close(CloseStatus.POLICY_VIOLATION.withReason("Too many open connections"));
            return;
        }
        broadcaster.send(session, Map.of("type", "connected", "userId", userId));
    }

    @Override
    protected void handleTextMessage(WebSocketSession session, TextMessage message) {
        Long userId = userIdOf(session);
        Long createdAt = sessionCreatedAtOf(session);
        if (userId == null || createdAt == null
                || userStatusCache.check(userId, createdAt) != UserStatusCache.SessionState.VALID) {
            closeQuietly(session, CloseStatus.NOT_ACCEPTABLE.withReason("Not authenticated"));
            return;
        }
        if (flooding(session)) return;

        UserLocationMessage msg;
        try {
            msg = objectMapper.readValue(message.getPayload(), UserLocationMessage.class);
        } catch (Exception e) {
            broadcaster.send(session, Map.of("type", "error", "message", "Malformed message"));
            return;
        }

        String type = msg.getType() == null ? "" : msg.getType().toLowerCase();
        switch (type) {
            case "subscribe" -> handleSubscribe(session, userId, msg);
            case "unsubscribe" -> broadcaster.unsubscribe(session);
            case "location" -> handleLocation(session, userId, msg);
            case "stop" -> handleStop(session, userId, msg);
            case "ping" -> broadcaster.send(session, Map.of("type", "pong"));
            default -> broadcaster.send(session, Map.of("type", "error", "message", "Unknown message type"));
        }
    }

    // ── Subscribe to one ride (members only) ──
    private void handleSubscribe(WebSocketSession session, Long userId, UserLocationMessage msg) {
        if (tooManySubscribes(session)) {
            broadcaster.send(session, Map.of("type", "error", "message", "Too many subscribe requests"));
            return;
        }
        Long rideId = msg.getRideId();

        if (!userLocationService.canSubscribe(rideId, userId)) {
            broadcaster.send(session, Map.of("type", "error", "message", "You are not a member of this ride"));
            closeQuietly(session, CloseStatus.POLICY_VIOLATION.withReason("Not a ride member"));
            return;
        }

        broadcaster.subscribe(session, rideId);
        broadcaster.send(session, Map.of("type", "subscribed", "rideId", rideId));

        // Hand the client the current positions immediately, then live
        // updates flow through broadcast().
        try {
            List<LiveLocationResponse> current =
                    userLocationService.getLiveLocations(rideId, userId);
            Map<String, Object> snapshot = new HashMap<>();
            snapshot.put("type", "snapshot");
            snapshot.put("rideId", rideId);
            snapshot.put("locations", current);
            broadcaster.send(session, snapshot);
        } catch (Exception e) {
            // Not fatal: the client still gets live updates.
        }
    }

    // ── Publish a position (members only, validated in the service) ──
    private void handleLocation(WebSocketSession session, Long userId, UserLocationMessage msg) {
        try {
            userLocationService.updateLocation(
                    msg.getRideId(), userId, msg.getLat(), msg.getLng(), msg.getAccuracy());
        } catch (ApiException e) {
            broadcaster.send(session, Map.of("type", "error", "message", e.getMessage()));
        } catch (Exception e) {
            broadcaster.send(session, Map.of("type", "error", "message", "Failed to store location"));
        }
    }

    // ── Stop sharing: delete my latest row and let the group remove my
    // marker right away. rideId is optional — when the client omits it we
    // fall back to the ride this socket subscribed to.
    private void handleStop(WebSocketSession session, Long userId, UserLocationMessage msg) {
        Long rideId = msg.getRideId() != null ? msg.getRideId() : broadcaster.rideOf(session);
        try {
            userLocationService.clearLocation(rideId, userId);
        } catch (ApiException e) {
            broadcaster.send(session, Map.of("type", "error", "message", e.getMessage()));
        } catch (Exception e) {
            broadcaster.send(session, Map.of("type", "error", "message", "Failed to clear location"));
        }
    }

    @Override
    public void afterConnectionClosed(WebSocketSession session, CloseStatus status) {
        broadcaster.unregister(session);
    }

    // ── Helpers ──

    private boolean flooding(WebSocketSession session) {
        Map<String, Object> attrs = session.getAttributes();
        long second = System.currentTimeMillis() / 1000;
        Object window = attrs.get("rideSecond");
        int count = window instanceof Long w && w == second && attrs.get("rideCount") instanceof Integer c ? c : 0;
        attrs.put("rideSecond", second);
        attrs.put("rideCount", count + 1);
        return count >= MAX_MESSAGES_PER_SECOND;
    }

    private boolean tooManySubscribes(WebSocketSession session) {
        Map<String, Object> attrs = session.getAttributes();
        long minute = System.currentTimeMillis() / 60_000;
        Object window = attrs.get("rideSubMinute");
        int count = window instanceof Long w && w == minute && attrs.get("rideSubCount") instanceof Integer c ? c : 0;
        attrs.put("rideSubMinute", minute);
        attrs.put("rideSubCount", count + 1);
        return count >= MAX_SUBSCRIBES_PER_MINUTE;
    }

    private Long userIdOf(WebSocketSession session) {
        Object v = session.getAttributes().get(SessionHandshakeInterceptor.WS_USER_ID);
        return v instanceof Number ? ((Number) v).longValue() : null;
    }

    private Long sessionCreatedAtOf(WebSocketSession session) {
        Object v = session.getAttributes().get(SessionHandshakeInterceptor.WS_SESSION_CREATED_AT);
        return v instanceof Number ? ((Number) v).longValue() : null;
    }

    private void closeQuietly(WebSocketSession session, CloseStatus status) {
        broadcaster.close(session, status);
    }
} // End of class

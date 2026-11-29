package vehicle.ridewise.config;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.util.Arrays;

// ============================================================
// AllowedOrigins — the ONE list of websites allowed to call this backend
//
// The REST API (WebConfig) and the live-ride socket (WebSocketConfig)
// read allowed origins through this component.
//
// HOW TO CHANGE IT (no code change needed)
//   ridewise.allowed-origins=https://your-frontend.pages.dev
//   (or the environment variable RIDEWISE_ALLOWED_ORIGINS)
//
//   ridewise.websocket.allowed-origins still works and, when set, applies
//   to the socket only.
//
// PATTERN SYNTAX (Spring "origin patterns")
//   https://*.pages.dev           sub-domains
//   http://localhost:[*]          any port
//   Separate entries with commas.
//
// Local development (localhost, 127.0.0.1) is always allowed as fallback.
// ============================================================
@Component
public class AllowedOrigins {

    static final String LOCAL_DEFAULTS =
            "http://localhost:[*],"
            + "http://127.0.0.1:[*]";

    private final String[] rest;
    private final String[] webSocket;

    public AllowedOrigins(
            @Value("${ridewise.allowed-origins:}") String restOrigins,
            @Value("${ridewise.websocket.allowed-origins:}") String wsOrigins) {

        String effectiveRest = (restOrigins == null || restOrigins.isBlank())
                ? LOCAL_DEFAULTS
                : restOrigins.trim() + "," + LOCAL_DEFAULTS;

        String effectiveWs = (wsOrigins == null || wsOrigins.isBlank())
                ? effectiveRest
                : wsOrigins.trim() + "," + LOCAL_DEFAULTS;

        this.rest = parse(effectiveRest);
        this.webSocket = parse(effectiveWs);
    }

    /** Origin patterns allowed to call /api/**. */
    public String[] forRest() {
        return rest.clone();
    }

    /** Origin patterns allowed to open /ws/rides. */
    public String[] forWebSocket() {
        return webSocket.clone();
    }

    // Split on commas, except inside a port list such as ":[8080,8081]".
    private static String[] parse(String value) {
        return Arrays.stream(value.split(",(?![^\\[]*\\])"))
                .map(String::trim)
                .filter(origin -> !origin.isEmpty())
                .distinct()
                .toArray(String[]::new);
    }
}

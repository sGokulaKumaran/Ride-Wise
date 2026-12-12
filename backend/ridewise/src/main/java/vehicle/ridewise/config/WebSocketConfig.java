package vehicle.ridewise.config;

import jakarta.websocket.server.ServerContainer;
import org.springframework.boot.web.context.WebServerInitializedEvent;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.event.EventListener;
import org.springframework.web.context.WebApplicationContext;
import org.springframework.web.socket.config.annotation.EnableWebSocket;
import org.springframework.web.socket.config.annotation.WebSocketConfigurer;
import org.springframework.web.socket.config.annotation.WebSocketHandlerRegistry;
import vehicle.ridewise.websocket.FleetSocketHandler;
import vehicle.ridewise.websocket.RideLocationSocketHandler;

@Configuration
@EnableWebSocket
public class WebSocketConfig implements WebSocketConfigurer {

    private final RideLocationSocketHandler rideLocationSocketHandler;
    private final FleetSocketHandler fleetSocketHandler;
    private final SessionHandshakeInterceptor sessionHandshakeInterceptor;
    private final AllowedOrigins allowedOrigins;

    public WebSocketConfig(RideLocationSocketHandler rideLocationSocketHandler,
                           FleetSocketHandler fleetSocketHandler,
                           SessionHandshakeInterceptor sessionHandshakeInterceptor,
                           AllowedOrigins allowedOrigins) {
        this.rideLocationSocketHandler = rideLocationSocketHandler;
        this.fleetSocketHandler = fleetSocketHandler;
        this.sessionHandshakeInterceptor = sessionHandshakeInterceptor;
        this.allowedOrigins = allowedOrigins;
    }

    @Override
    public void registerWebSocketHandlers(WebSocketHandlerRegistry registry) {
        registry.addHandler(rideLocationSocketHandler, "/ws/rides")
                .addInterceptors(sessionHandshakeInterceptor)
                .setAllowedOriginPatterns(allowedOrigins.forWebSocket());

        registry.addHandler(fleetSocketHandler, "/ws/fleet")
                .addInterceptors(sessionHandshakeInterceptor)
                .setAllowedOriginPatterns(allowedOrigins.forWebSocket());
    }

    @EventListener
    public void onServerInitialized(WebServerInitializedEvent event) {
        if (event.getApplicationContext() instanceof WebApplicationContext wac
                && wac.getServletContext() != null) {
            Object attr = wac.getServletContext().getAttribute("jakarta.websocket.server.ServerContainer");
            if (attr instanceof ServerContainer container) {
                container.setDefaultMaxSessionIdleTimeout(120_000L);
            }
        }
    }
}

package dev.dave.shakers.config;

import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Lazy;
import org.springframework.messaging.simp.config.ChannelRegistration;
import org.springframework.messaging.simp.config.MessageBrokerRegistry;
import org.springframework.scheduling.TaskScheduler;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.web.socket.config.annotation.EnableWebSocketMessageBroker;
import org.springframework.web.socket.config.annotation.StompEndpointRegistry;
import org.springframework.web.socket.config.annotation.WebSocketMessageBrokerConfigurer;

import java.time.Duration;

/**
 * STOMP over WebSocket at /ws. Clients subscribe to /topic/games/{gameId}/line (LineBroadcaster).
 * <p>
 * ONE SERVER INSTANCE ONLY. The simple broker keeps subscriptions in this process's memory, so a snapshot sent
 * by one instance never reaches clients connected to another. Running a second instance needs a broker between
 * them first (RabbitMQ's STOMP relay, or Redis pub/sub). One instance is right for v1.
 * <p>
 * Heartbeats: phone networks drop WebSocket connections without a word, and without heartbeats the app would keep
 * showing a stale line with no idea. Each side sends one every app.websocket.heartbeat (10s), as long as the client
 * asks for them on CONNECT (@stomp/stompjs does by default). The app treats a missed heartbeat as a dropped
 * connection: reconnect, then GET the line. The broker closes a client it hasn't heard from in 3 intervals.
 * The app also reconnects and GETs the line whenever it comes back to the foreground.
 */
@Configuration
@EnableWebSocketMessageBroker
public class WebSocketConfig implements WebSocketMessageBrokerConfigurer {

    private final JwtDecoder jwtDecoder;
    private final long heartbeatMillis;
    private final TaskScheduler messageBrokerTaskScheduler;

    // messageBrokerTaskScheduler is the scheduler Spring already creates for the message broker, so no second
    // TaskScheduler bean competes with the @Scheduled jobs. @Lazy because this configurer helps build that bean.
    public WebSocketConfig(JwtDecoder jwtDecoder,
                           @Value("${app.websocket.heartbeat}") Duration heartbeat,
                           @Lazy @Qualifier("messageBrokerTaskScheduler") TaskScheduler messageBrokerTaskScheduler) {
        this.jwtDecoder = jwtDecoder;
        this.heartbeatMillis = heartbeat.toMillis();
        this.messageBrokerTaskScheduler = messageBrokerTaskScheduler;
    }

    // Any origin: origin checks protect cookie sessions, and here a connection only gets in with a token on CONNECT
    @Override
    public void registerStompEndpoints(StompEndpointRegistry registry) {
        registry.addEndpoint("/ws").setAllowedOriginPatterns("*");
    }

    @Override
    public void configureMessageBroker(MessageBrokerRegistry registry) {
        registry.enableSimpleBroker("/topic")
                // {server sends at least this often, server expects the client at least this often}.
                // The interval agreed with a client is the larger of what each side offers: 10s here. But the
                // broker's heartbeat task runs at the smaller of these two values, and sends only once more than
                // 10s have passed since the last real message (heartbeats don't reset that clock, so after that it
                // sends on every run). Offering {10s, 10s}, silence after a message lasted up to 20s (measured
                // 18.4s), right at @stomp/stompjs's dead-connection limit of 2 x 10s. Offering 5s makes the task
                // run every 5s: at most 15s of silence after a message (measured 13-14s), then one every 5s.
                .setHeartbeatValue(new long[]{heartbeatMillis / 2, heartbeatMillis})
                .setTaskScheduler(messageBrokerTaskScheduler);
    }

    @Override
    public void configureClientInboundChannel(ChannelRegistration registration) {
        registration.interceptors(new StompAuthInterceptor(jwtDecoder));
    }
}

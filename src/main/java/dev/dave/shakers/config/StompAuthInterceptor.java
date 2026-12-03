package dev.dave.shakers.config;

import org.springframework.messaging.Message;
import org.springframework.messaging.MessageChannel;
import org.springframework.messaging.simp.stomp.StompCommand;
import org.springframework.messaging.simp.stomp.StompHeaderAccessor;
import org.springframework.messaging.support.ChannelInterceptor;
import org.springframework.messaging.support.MessageHeaderAccessor;
import org.springframework.security.authentication.BadCredentialsException;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.oauth2.jwt.JwtException;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;

/**
 * Authenticates WebSocket connections on the STOMP CONNECT frame, not on the HTTP request that opens the socket:
 * React Native can't reliably put headers on that first request, but it can on CONNECT. The token is checked by
 * the same JwtDecoder as HTTP requests. Throwing here makes Spring answer with an ERROR frame and close the socket.
 */
public class StompAuthInterceptor implements ChannelInterceptor {

    private static final String BEARER = "Bearer ";

    private final JwtDecoder jwtDecoder;

    public StompAuthInterceptor(JwtDecoder jwtDecoder) {
        this.jwtDecoder = jwtDecoder;
    }

    @Override
    public Message<?> preSend(Message<?> message, MessageChannel channel) {
        StompHeaderAccessor accessor = MessageHeaderAccessor.getAccessor(message, StompHeaderAccessor.class);
        if (accessor == null || accessor.getCommand() != StompCommand.CONNECT) {
            return message;
        }
        String header = accessor.getFirstNativeHeader("Authorization");
        if (header == null || !header.startsWith(BEARER)) {
            throw new BadCredentialsException("Missing bearer token");
        }
        Jwt jwt;
        try {
            jwt = jwtDecoder.decode(header.substring(BEARER.length()));
        } catch (JwtException e) {
            throw new BadCredentialsException("Invalid token", e);
        }
        accessor.setUser(new JwtAuthenticationToken(jwt));
        return message;
    }
}

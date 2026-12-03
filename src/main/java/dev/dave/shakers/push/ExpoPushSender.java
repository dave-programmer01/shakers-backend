package dev.dave.shakers.push;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;

import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * Sends through Expo's push API: POST an array of {to, title, body, data}, get back one ticket per message,
 * in the same order. A ticket with error DeviceNotRegistered means that token is dead.
 */
@Slf4j
@Component
@ConditionalOnProperty(name = "app.push.sender", havingValue = "expo")
public class ExpoPushSender implements PushSender {

    static final String SEND_URL = "https://exp.host/--/api/v2/push/send";

    // Expo accepts at most 100 messages per request
    private static final int MAX_PER_REQUEST = 100;

    private final RestClient restClient;

    public ExpoPushSender(RestClient.Builder restClientBuilder) {
        this.restClient = restClientBuilder.build();
    }

    @Override
    public Set<String> send(List<PushMessage> messages) {
        Set<String> deadTokens = new HashSet<>();
        for (int from = 0; from < messages.size(); from += MAX_PER_REQUEST) {
            List<PushMessage> batch = messages.subList(from, Math.min(from + MAX_PER_REQUEST, messages.size()));
            ExpoResponse response = restClient.post()
                    .uri(SEND_URL)
                    .contentType(MediaType.APPLICATION_JSON)
                    .accept(MediaType.APPLICATION_JSON)
                    .body(batch)
                    .retrieve()
                    .body(ExpoResponse.class);
            List<Ticket> tickets = response == null || response.data() == null ? List.of() : response.data();
            for (int i = 0; i < Math.min(tickets.size(), batch.size()); i++) {
                Ticket ticket = tickets.get(i);
                if (!"error".equals(ticket.status())) {
                    continue;
                }
                if (ticket.details() != null && "DeviceNotRegistered".equals(ticket.details().error())) {
                    deadTokens.add(batch.get(i).to());
                } else {
                    log.warn("Expo rejected a push to {}: {}", batch.get(i).to(), ticket.message());
                }
            }
        }
        return deadTokens;
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    record ExpoResponse(List<Ticket> data) {
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    record Ticket(String status, String message, Details details) {
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    record Details(String error) {
    }
}

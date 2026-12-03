package dev.dave.shakers.push;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

@Slf4j
@Component
@RequiredArgsConstructor
public class PushDelivery {

    private final PushTokenRepository tokens;
    private final PushSender sender;

    // Every phone of every one of these users gets the message. Best effort: the app shows the same state
    // from the line and /me/matches/pending, so a failed push is logged, never retried.
    public void toUsers(Collection<UUID> userIds, String title, String body, Map<String, Object> data) {
        if (userIds.isEmpty()) {
            return;
        }
        List<String> to = tokens.findTokensByUserIds(userIds);
        if (to.isEmpty()) {
            return;
        }
        try {
            Set<String> deadTokens = sender.send(to.stream().map(token -> new PushMessage(token, title, body, data)).toList());
            if (!deadTokens.isEmpty()) {
                tokens.deleteByTokenIn(deadTokens);
                log.info("Deleted {} push tokens that are no longer registered", deadTokens.size());
            }
        } catch (RuntimeException e) {
            log.warn("Couldn't send push \"{}\" to {} phones", title, to.size(), e);
        }
    }
}

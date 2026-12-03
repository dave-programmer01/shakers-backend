package dev.dave.shakers.push;

import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.Set;

// Local development only: pushes go to the log instead of a phone
@Slf4j
@Component
@ConditionalOnProperty(name = "app.push.sender", havingValue = "logging", matchIfMissing = true)
public class LoggingPushSender implements PushSender {

    @Override
    public Set<String> send(List<PushMessage> messages) {
        messages.forEach(message -> log.info("Push to {} | {} | {} | {}",
                message.to(), message.title(), message.body(), message.data()));
        return Set.of();
    }
}

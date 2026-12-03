package dev.dave.shakers.email;

import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

// Local development only: the email body (including login codes) goes to the log instead of an inbox.
@Slf4j
@Component
public class LoggingEmailSender implements EmailSender {

    @Override
    public void send(String to, String subject, String body) {
        log.info("Email to {} | {} | {}", to, subject, body);
    }
}

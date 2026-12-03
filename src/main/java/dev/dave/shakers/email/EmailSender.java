package dev.dave.shakers.email;

public interface EmailSender {

    void send(String to, String subject, String body);
}

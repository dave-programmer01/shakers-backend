package dev.dave.shakers.push;

import java.util.List;
import java.util.Set;

// Same setup as EmailSender: LoggingPushSender for development, ExpoPushSender in production
// (app.push.sender), and nothing outside this package changes when you swap them.
public interface PushSender {

    // Returns the tokens the push service says are no longer registered (the app was uninstalled, say);
    // PushDelivery deletes them
    Set<String> send(List<PushMessage> messages);
}

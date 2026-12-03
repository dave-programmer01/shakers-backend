package dev.dave.shakers.push;

import java.util.List;
import java.util.Set;
import java.util.concurrent.CopyOnWriteArrayList;

// Records every push instead of sending it. Thread-safe: pushes arrive on the push executor.
public class RecordingPushSender implements PushSender {

    private final List<PushMessage> sent = new CopyOnWriteArrayList<>();

    @Override
    public Set<String> send(List<PushMessage> messages) {
        sent.addAll(messages);
        return Set.of();
    }

    public List<PushMessage> sent() {
        return List.copyOf(sent);
    }
}

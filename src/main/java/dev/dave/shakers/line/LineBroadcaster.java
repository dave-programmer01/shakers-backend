package dev.dave.shakers.line;

import lombok.extern.slf4j.Slf4j;
import org.springframework.messaging.simp.SimpMessagingTemplate;
import org.springframework.scheduling.annotation.Async;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.event.TransactionPhase;
import org.springframework.transaction.event.TransactionalEventListener;
import org.springframework.transaction.support.TransactionTemplate;

import java.util.UUID;

/**
 * Sends the full line view to /topic/games/{gameId}/line after every change.
 * <p>
 * Only after the commit. Sent while the transaction is still open, a snapshot could show clients a state that
 * then rolls back, or reach them before the commit so the GET they make in response still reads the old state.
 * A full snapshot, not a diff: a diff falls apart as soon as one message is lost or arrives out of order, while
 * a snapshot with a lineVersion is always right on its own. Sending the same one twice is harmless.
 */
@Slf4j
@Component
public class LineBroadcaster {

    private final LineService lineService;
    private final SimpMessagingTemplate messaging;
    private final TransactionTemplate newReadOnlyTransaction;

    public LineBroadcaster(LineService lineService, SimpMessagingTemplate messaging,
                           PlatformTransactionManager transactionManager) {
        this.lineService = lineService;
        this.messaging = messaging;
        // A transaction of its own. (This runs on its own thread anyway; REQUIRES_NEW keeps it right even if
        // @Async is ever removed, since right after a commit a REQUIRED call would join the finished transaction.)
        this.newReadOnlyTransaction = new TransactionTemplate(transactionManager);
        newReadOnlyTransaction.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
        newReadOnlyTransaction.setReadOnly(true);
    }

    // Async: built on the after-commit executor, never in the committing thread (see AsyncConfig for why)
    @Async("afterCommitExecutor")
    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
    public void lineChanged(LineChangedEvent event) {
        try {
            LineResponse snapshot = newReadOnlyTransaction.execute(status -> lineService.getLine(event.gameId()));
            messaging.convertAndSend(topic(event.gameId()), snapshot);
        } catch (RuntimeException e) {
            // The change is already committed; a failed broadcast just means clients catch up with the next
            // snapshot, or a GET
            log.warn("Couldn't broadcast the line for game {}", event.gameId(), e);
        }
    }

    static String topic(UUID gameId) {
        return "/topic/games/" + gameId + "/line";
    }
}

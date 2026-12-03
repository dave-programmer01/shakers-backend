package dev.dave.shakers.push;

import dev.dave.shakers.games.GameTable;
import dev.dave.shakers.games.GameTableRepository;
import dev.dave.shakers.line.PartiesPulledEvent;
import dev.dave.shakers.line.PartySkippedEvent;
import dev.dave.shakers.line.QueuePartyMemberRepository;
import dev.dave.shakers.matches.MatchPendingEvent;
import dev.dave.shakers.matches.MatchRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.scheduling.annotation.Async;
import org.springframework.stereotype.Component;
import org.springframework.transaction.event.TransactionPhase;
import org.springframework.transaction.event.TransactionalEventListener;

import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * What triggers a push. Like the WebSocket snapshots, only after the change commits: a rolled-back join pushes
 * nothing. And asynchronously, on the after-commit executor (AsyncConfig), so no HTTP request ever waits on Expo.
 */
@Component
@RequiredArgsConstructor
public class PushNotifications {

    private final PushDelivery push;
    private final QueuePartyMemberRepository members;
    private final MatchRepository matches;
    private final GameTableRepository tables;

    @Async("afterCommitExecutor")
    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
    public void partiesPulled(PartiesPulledEvent event) {
        push.toUsers(members.findUserIdsByPartyIds(event.partyIds()),
                "You're up",
                "Head to " + tableName(event.tableId()) + " and tap \"I'm here\" within 2 minutes.",
                Map.of("type", "YOU_ARE_UP", "tableId", event.tableId()));
    }

    @Async("afterCommitExecutor")
    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
    public void matchPending(MatchPendingEvent event) {
        push.toUsers(matches.findLosingUserIds(event.matchId()),
                "Confirm your result",
                "Your opponent reported a win. Confirm it, or reject it if that's not what happened.",
                Map.of("type", "CONFIRM_MATCH", "matchId", event.matchId()));
    }

    @Async("afterCommitExecutor")
    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
    public void partySkipped(PartySkippedEvent event) {
        push.toUsers(members.findUserIdsByPartyIds(List.of(event.partyId())),
                "You were skipped",
                "You didn't check in at " + tableName(event.tableId()) + " in time. Join the line again when you're back.",
                Map.of("type", "SKIPPED", "tableId", event.tableId()));
    }

    private String tableName(UUID tableId) {
        return tables.findById(tableId).map(GameTable::getName).orElse("your table");
    }
}

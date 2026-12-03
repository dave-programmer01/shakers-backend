package dev.dave.shakers.matches;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.time.Clock;
import java.time.Duration;
import java.util.List;
import java.util.UUID;

// If the losing side hasn't objected within 24 hours, they've accepted the result. Ducking a loss now takes an
// explicit Reject, which can be counted later, instead of just doing nothing.
@Slf4j
@Component
@RequiredArgsConstructor
public class MatchAutoConfirmJob {

    static final Duration CONFIRM_WITHIN = Duration.ofHours(24);

    private final MatchRepository matches;
    private final MatchService matchService;
    private final Clock clock;

    // Not @Transactional, and not one bulk UPDATE: each match is rated, so each gets its own transaction
    // (MatchService.autoConfirm, called through the proxy). One failure doesn't roll back the rest; the
    // next run retries it.
    @Scheduled(cron = "${app.matches.auto-confirm-cron}")
    public void autoConfirmOverdueMatches() {
        List<UUID> overdue = matches.findPendingReportedBefore(clock.instant().minus(CONFIRM_WITHIN));
        int confirmed = 0;
        for (UUID matchId : overdue) {
            try {
                if (matchService.autoConfirm(matchId)) {
                    confirmed++;
                }
            } catch (RuntimeException e) {
                log.error("Couldn't auto-confirm match {}; the next run will try again", matchId, e);
            }
        }
        if (confirmed > 0) {
            log.info("Auto-confirmed {} matches nobody answered within 24 hours", confirmed);
        }
    }
}

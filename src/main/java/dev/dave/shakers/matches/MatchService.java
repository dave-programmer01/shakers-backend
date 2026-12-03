package dev.dave.shakers.matches;

import dev.dave.shakers.common.NotFoundException;
import dev.dave.shakers.games.Game;
import dev.dave.shakers.games.GameTable;
import dev.dave.shakers.games.GameTableRepository;
import dev.dave.shakers.line.LineResponse;
import dev.dave.shakers.line.LineService;
import dev.dave.shakers.line.PartyStatus;
import dev.dave.shakers.line.QueueParty;
import dev.dave.shakers.line.QueuePartyMember;
import dev.dave.shakers.line.QueuePartyRepository;
import dev.dave.shakers.line.TableStatus;
import dev.dave.shakers.ratings.RatingService;
import lombok.RequiredArgsConstructor;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.Locale;
import java.util.UUID;

@Service
@RequiredArgsConstructor
public class MatchService {

    private final LineService lineService;
    private final GameTableRepository tables;
    private final QueuePartyRepository parties;
    private final MatchRepository matches;
    private final RatingService ratings;
    private final ApplicationEventPublisher events;
    private final Clock clock;

    /**
     * Records the game just played at a table. Winner stays: the losing party is DONE and the next party
     * in line comes up to play the winners. A loser reporting their own loss is confirmed straight away,
     * which is also how you forfeit: walking away mid-game is reporting your own loss.
     */
    @Transactional
    public ReportResultResponse reportResult(UUID tableId, UUID reporterId, ReportResultRequest request) {
        GameTable table = tables.findById(tableId).orElseThrow(() -> new NotFoundException("Table not found"));
        // Reporting ends a party and refills the table, so it changes the line: lock, version + 1, snapshot event
        Game game = lineService.lockForLineChange(table.getGame().getId());

        List<QueueParty> playing = parties.findByTableIdAndStatusOrderByJoinedAtAscIdAsc(tableId, PartyStatus.PLAYING);
        // "Are you at this table?" before "is the table in the right state?", as in LineService.addPartner
        if (playing.stream().noneMatch(party -> party.hasActiveMember(reporterId))) {
            throw status(HttpStatus.FORBIDDEN, "Only a player at this table can report its result.");
        }
        if (TableStatus.of(playing) != TableStatus.IN_PLAY) {
            throw status(HttpStatus.CONFLICT, "There's no game in play at this table.");
        }
        if (request.winningPartyId().equals(request.losingPartyId())) {
            throw status(HttpStatus.BAD_REQUEST, "The winning and losing parties must be different.");
        }
        QueueParty winner = playing.stream()
                .filter(party -> party.getId().equals(request.winningPartyId()))
                .findFirst()
                .orElseThrow(() -> status(HttpStatus.BAD_REQUEST, "winningPartyId isn't one of the parties at this table."));
        QueueParty loser = playing.getFirst() == winner ? playing.get(1) : playing.getFirst();
        // A stale report: the loser it names has already left the table. This is the second tap on "we won", or
        // the second doubles winner reporting; it must not be scored against the party that just came up.
        if (!loser.getId().equals(request.losingPartyId())) {
            throw status(HttpStatus.CONFLICT, "This table has changed since you looked. Refresh and report again.");
        }

        Instant now = clock.instant();
        boolean anyGuest = playing.stream()
                .flatMap(party -> party.getMembers().stream())
                .anyMatch(member -> member.getUser() == null);
        boolean reporterLost = loser.hasActiveMember(reporterId);
        MatchFormat format = winner.getMembers().size() == 1 ? MatchFormat.SINGLES : MatchFormat.DOUBLES;

        Match match = new Match(game, table, format, !anyGuest, reporterId, now);
        for (QueueParty party : playing) {
            Side side = party == playing.getFirst() ? Side.A : Side.B;
            MatchResult result = party == winner ? MatchResult.WIN : MatchResult.LOSS;
            party.getMembers().stream()
                    .filter(QueuePartyMember::isActive)
                    .forEach(member -> match.addParticipant(member.getUser(), member.getGuestName(), side, result));
        }
        matches.save(match);
        // Nothing rated means nothing to confirm, and a loser admitting the loss needs nobody's sign-off
        if (!match.isRated() || reporterLost) {
            markConfirmed(match, reporterId, now);
        } else {
            // The losing side gets a push: confirm or reject
            events.publishEvent(new MatchPendingEvent(match.getId()));
        }

        // The winners stay on, and they just played here, so they count as checked in: they can't be skipped
        winner.checkIn(now);
        loser.end(PartyStatus.DONE);
        lineService.fillTables(game.getId());
        List<QueueParty> nowPlaying = parties.findByTableIdAndStatusOrderByJoinedAtAscIdAsc(tableId, PartyStatus.PLAYING);
        return new ReportResultResponse(match.getId(), match.getStatus(), LineResponse.Table.of(table, nowPlaying));
    }

    @Transactional
    public MatchResponse confirm(UUID matchId, UUID userId) {
        Match match = lockedMatch(matchId);
        checkPendingForLoser(match, userId);
        markConfirmed(match, userId, clock.instant());
        // saveAndFlush so the version check runs here, inside the transaction
        return MatchResponse.from(matches.saveAndFlush(match));
    }

    // Writes no ratings, but takes the lock anyway so every way a match gets resolved happens one at a time
    @Transactional
    public MatchResponse reject(UUID matchId, UUID userId) {
        Match match = lockedMatch(matchId);
        checkPendingForLoser(match, userId);
        match.reject(userId, clock.instant());
        return MatchResponse.from(matches.saveAndFlush(match));
    }

    /**
     * Confirms a result nobody answered within 24 hours (MatchAutoConfirmJob, one transaction per match).
     * resolvedBy stays null: that's how an auto-confirmed match reads. Returns false if the losing side
     * confirmed or rejected it while this was waiting for the lock.
     */
    @Transactional
    public boolean autoConfirm(UUID matchId) {
        Match match = lockedMatch(matchId);
        if (match.getStatus() != MatchStatus.PENDING) {
            return false;
        }
        markConfirmed(match, null, clock.instant());
        matches.saveAndFlush(match);
        return true;
    }

    // What the confirm screen and the push notification (T19) read
    @Transactional(readOnly = true)
    public List<MatchResponse> pendingFor(UUID userId) {
        return matches.findPendingForLoser(userId).stream().map(MatchResponse::from).toList();
    }

    // Every confirmation comes through here: the losing side confirming, results that confirm themselves when
    // reported, and auto-confirms. Every caller holds the game lock, which RatingService.apply relies on.
    private void markConfirmed(Match match, UUID confirmedBy, Instant at) {
        match.confirm(confirmedBy, at);
        ratings.apply(match);
    }

    /**
     * Takes the match's game lock, then loads the match. Ratings belong to a game, and everything that writes
     * them holds that game's lock, so confirms touching the same players run one at a time. Loading after the
     * lock means the match is read as it is now, not as it was before waiting. @Version on Match stays as a
     * second safeguard in case something skips this rule later.
     */
    private Match lockedMatch(UUID matchId) {
        UUID gameId = matches.findGameIdById(matchId).orElseThrow(() -> new NotFoundException("Match not found"));
        lineService.lockGame(gameId);
        return matches.findById(matchId).orElseThrow(() -> new NotFoundException("Match not found"));
    }

    private static void checkPendingForLoser(Match match, UUID userId) {
        if (!match.isLoser(userId)) {
            throw status(HttpStatus.FORBIDDEN, "Only the losing side can confirm or reject this result.");
        }
        if (match.getStatus() != MatchStatus.PENDING) {
            throw status(HttpStatus.CONFLICT,
                    "This result is already " + match.getStatus().name().toLowerCase(Locale.ROOT) + ".");
        }
    }

    private static ResponseStatusException status(HttpStatus status, String message) {
        return new ResponseStatusException(status, message);
    }
}

package dev.dave.shakers.line;

import dev.dave.shakers.common.NotFoundException;
import dev.dave.shakers.games.Game;
import dev.dave.shakers.games.GameRepository;
import dev.dave.shakers.games.GameTable;
import dev.dave.shakers.games.GameTableRepository;
import dev.dave.shakers.users.User;
import dev.dave.shakers.users.UserRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.Deque;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.stream.Stream;

/**
 * The line for each game.
 * <p>
 * Locking rule: everything that changes a line is @Transactional and calls lockForLineChange() first. That's
 * every changing method here, and reporting a result (MatchService.reportResult). It takes the game lock, which
 * makes joining, leaving and filling tables for one game happen one at a time, so
 * "at most 2 parties per table", "no table filled twice at once" and "no double-tap duplicates"
 * hold without any further locking. Every method locks the same single row, so two of them can
 * never wait on each other's locks. It also bumps lineVersion and publishes a LineChangedEvent, which
 * LineBroadcaster turns into a snapshot for WebSocket subscribers once the change has committed.
 */
@Service
@RequiredArgsConstructor
public class LineService {

    private static final int PARTIES_PER_TABLE = 2;

    // How long a party that's been called up has to check in before the other party can skip them
    private static final Duration SKIP_AFTER = Duration.ofMinutes(2);

    private final GameRepository games;
    private final GameTableRepository tables;
    private final QueuePartyRepository parties;
    private final QueuePartyMemberRepository members;
    private final UserRepository users;
    private final ApplicationEventPublisher events;
    private final Clock clock;

    @Transactional
    public PartyResponse join(UUID gameId, UUID userId, PartnerRequest partner) {
        Game game = lockForLineChange(gameId);
        if (!game.isActive()) {
            throw new NotFoundException("Game not found");
        }
        User user = users.findById(userId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.UNAUTHORIZED, "This account no longer exists."));
        // The line is shown by username, so every user in it needs one
        if (user.getUsername() == null) {
            throw conflict("Set a username first.");
        }
        // These checks only make the 409 message friendly. The unique index on active members is what
        // actually guarantees one party per user, including against a join to another game (different lock).
        if (members.existsByUserIdAndActiveTrue(userId)) {
            throw conflict("You're already in a line.");
        }

        QueueParty party = new QueueParty(game, clock.instant());
        if (partner == null) {
            party.addUser(user);
        } else if (partner.userId() != null) {
            User partnerUser = findPartnerUser(userId, partner.userId());
            if (members.existsByUserIdAndActiveTrue(partnerUser.getId())) {
                throw conflict("Your partner is already in a line.");
            }
            // Insert user members in id order. Two joins to different games that name each other as
            // partner don't share a lock; inserting in the same order makes the second one wait on the
            // unique index and then fail with 409, instead of each waiting on the other (a deadlock).
            Stream.of(user, partnerUser).sorted(Comparator.comparing(User::getId)).forEach(party::addUser);
        } else {
            party.addUser(user);
            party.addGuest(partner.guestName().strip());
        }

        // saveAndFlush so a unique index violation is thrown here (409), before fillTables changes anything
        parties.saveAndFlush(party);
        // A call inside this class skips the Spring proxy, so fillTables's @Transactional does nothing
        // here: it runs in this transaction, under the lock taken above
        fillTables(gameId);
        return PartyResponse.from(party);
    }

    /**
     * You can leave unless your table is IN_PLAY (walking away mid-game is a forfeit, T12). That covers
     * a waiting party, a party alone at a table, and either side of a NEEDS_PARTNER table, which is also
     * how a NEEDS_PARTNER table ends when nobody can find a partner. The whole party leaves together.
     */
    @Transactional
    public void leave(UUID gameId, UUID userId) {
        lockForLineChange(gameId);
        QueueParty party = parties.findActiveByUserId(userId)
                .filter(found -> found.getGame().getId().equals(gameId))
                .orElseThrow(() -> new NotFoundException("You're not in this line"));
        if (party.getStatus() == PartyStatus.PLAYING && statusOf(party.getTable()) == TableStatus.IN_PLAY) {
            throw conflict("Your game is in play. Report a result to leave the table.");
        }
        party.end(PartyStatus.LEFT);
        // A party leaving a table frees a spot on it
        fillTables(gameId);
    }

    /**
     * Seats the oldest waiting parties at any active table with fewer than 2 parties, tables in name order.
     * Public and @Transactional so a caller outside this class (T12) gets a transaction and the lock.
     * Calls from inside this class run in the caller's transaction; locking the same row again there is a no-op.
     */
    @Transactional
    public void fillTables(UUID gameId) {
        lockGame(gameId);
        Deque<QueueParty> waiting = new ArrayDeque<>(
                parties.findByGameIdAndStatusOrderByJoinedAtAscIdAsc(gameId, PartyStatus.WAITING));
        if (waiting.isEmpty()) {
            return;
        }
        // Pulled parties start the 2-minute check-in clock. A party already at the table keeps its check-in.
        Instant now = clock.instant();
        for (GameTable table : tables.findByGameIdAndActiveTrueOrderByName(gameId)) {
            long playing = parties.countByTableIdAndStatus(table.getId(), PartyStatus.PLAYING);
            List<UUID> pulled = new ArrayList<>();
            while (playing < PARTIES_PER_TABLE && !waiting.isEmpty()) {
                QueueParty next = waiting.poll();
                next.seatAt(table, now);
                pulled.add(next.getId());
                playing++;
            }
            if (!pulled.isEmpty()) {
                events.publishEvent(new PartiesPulledEvent(table.getId(), pulled));
            }
        }
    }

    // "I'm here." Under the game lock because it decides whether a skip can go through: without it, a skip
    // could read "not checked in" just before the check-in commits, and then overwrite it.
    @Transactional
    public LineResponse.Table checkIn(UUID tableId, UUID userId) {
        GameTable table = findTable(tableId);
        lockForLineChange(table.getGame().getId());
        List<QueueParty> playing = playingAt(tableId);
        QueueParty party = playing.stream()
                .filter(found -> found.hasActiveMember(userId))
                .findFirst()
                .orElseThrow(() -> forbidden("Only a player at this table can check in."));
        party.checkIn(clock.instant());
        return LineResponse.Table.of(table, playing);
    }

    /**
     * "He's not here, next." Either party can skip the other, if the other hasn't checked in and was called up
     * 2 or more minutes ago. A checked-in party can never be skipped, so nobody gets skipped mid-game.
     */
    @Transactional
    public LineResponse.Table skip(UUID tableId, UUID callerId, UUID targetPartyId) {
        // The table is read before the lock only to learn its game; a table never changes game
        GameTable table = findTable(tableId);
        UUID gameId = table.getGame().getId();
        lockForLineChange(gameId);

        List<QueueParty> playing = playingAt(tableId);
        QueueParty callersParty = playing.stream()
                .filter(party -> party.hasActiveMember(callerId))
                .findFirst()
                .orElseThrow(() -> forbidden("Only the other party at this table can skip."));
        if (callersParty.getId().equals(targetPartyId)) {
            throw forbidden("Only the other party at this table can skip.");
        }
        // Like losingPartyId: the caller names the party they saw, and the table may have moved on since
        QueueParty target = playing.stream()
                .filter(party -> party.getId().equals(targetPartyId))
                .findFirst()
                .orElseThrow(() -> conflict("That party isn't at this table any more."));
        Instant now = clock.instant();
        if (target.getCheckedInAt() != null) {
            throw conflict("They've checked in, so they can't be skipped.");
        }
        if (now.isBefore(target.getPulledAt().plus(SKIP_AFTER))) {
            throw conflict("They have 2 minutes from being called up to check in.");
        }

        // Skipping is a tap at the table, so the skipper is clearly here: the party pulled up next can't skip them
        callersParty.checkIn(now);
        target.end(PartyStatus.NO_SHOW);
        events.publishEvent(new PartySkippedEvent(tableId, target.getId()));
        fillTables(gameId);
        return LineResponse.Table.of(table, playingAt(tableId));
    }

    // The nightly reset (LineResetJob), one game per transaction. It changes the line, so it takes the lock.
    @Transactional
    public int closeLine(UUID gameId) {
        lockForLineChange(gameId);
        List<QueueParty> open = parties.findWithMembers(gameId, List.of(PartyStatus.WAITING, PartyStatus.PLAYING));
        open.forEach(party -> party.end(PartyStatus.CLOSED));
        return open.size();
    }

    // The oldest waiting solo party for the table's game. Skipping them ahead is fair: they play sooner.
    @Transactional(readOnly = true)
    public PartnerSuggestionResponse suggestPartner(UUID tableId) {
        GameTable table = findTable(tableId);
        List<QueueParty> waiting = parties.findWithMembers(table.getGame().getId(), List.of(PartyStatus.WAITING));
        for (int i = 0; i < waiting.size(); i++) {
            if (waiting.get(i).getMembers().size() == 1) {
                return new PartnerSuggestionResponse(LineResponse.Party.of(waiting.get(i), i + 1));
            }
        }
        return new PartnerSuggestionResponse(null);
    }

    /**
     * Fills the short side of a NEEDS_PARTNER table: the 1-member party facing a pair. That's either the
     * solo that stayed on or the solo that just came up; the same code handles both.
     */
    @Transactional
    public LineResponse.Table addPartner(UUID tableId, UUID callerId, PartnerRequest partner) {
        // The table is read before the lock only to learn its game; a table never changes game
        GameTable table = findTable(tableId);
        UUID gameId = table.getGame().getId();
        lockForLineChange(gameId);

        List<QueueParty> playing = playingAt(tableId);
        QueueParty callersParty = playing.stream()
                .filter(party -> party.hasActiveMember(callerId))
                .findFirst()
                .orElseThrow(() -> forbidden("Only the short side of this table can add a partner."));
        if (TableStatus.of(playing) != TableStatus.NEEDS_PARTNER) {
            throw conflict("This table doesn't need a partner.");
        }
        if (callersParty.getMembers().size() != 1) {
            throw forbidden("Only the short side of this table can add a partner.");
        }

        if (partner.guestName() != null) {
            callersParty.addGuest(partner.guestName().strip());
        } else {
            User partnerUser = findPartnerUser(callerId, partner.userId());
            Optional<QueueParty> current = parties.findActiveByUserId(partnerUser.getId());
            if (current.isPresent()) {
                QueueParty waitingSolo = current.get();
                boolean isWaitingSoloHere = waitingSolo.getStatus() == PartyStatus.WAITING
                        && waitingSolo.getGame().getId().equals(gameId)
                        && waitingSolo.getMembers().size() == 1;
                if (!isWaitingSoloHere) {
                    throw conflict("Your partner is already in another line or party.");
                }
                waitingSolo.end(PartyStatus.LEFT);
                // Hibernate's flush runs every insert before every update, whatever order the changes were
                // made in. Without this flush, the new active membership below would reach the database while
                // the old one is still active, and the unique index would reject it.
                parties.flush();
            }
            callersParty.addUser(partnerUser);
        }
        // Insert the new member now, so a unique index violation (say, a join to another game at the same
        // moment) is thrown here as a 409
        parties.flush();
        return LineResponse.Table.of(table, playing);
    }

    @Transactional
    public GameTable addTable(UUID gameId, String name) {
        Game game = lockForLineChange(gameId);
        // saveAndFlush so a duplicate name fails here (409) before fillTables runs
        GameTable table = tables.saveAndFlush(new GameTable(game, name));
        fillTables(gameId);
        return table;
    }

    @Transactional
    public GameTable setTableActive(UUID tableId, boolean active) {
        // The table is read before the lock only to learn its game; a table never changes game
        GameTable table = findTable(tableId);
        UUID gameId = table.getGame().getId();
        lockForLineChange(gameId);
        if (!active && parties.countByTableIdAndStatus(tableId, PartyStatus.PLAYING) > 0) {
            throw conflict("Players are on this table.");
        }
        table.setActive(active);
        if (active) {
            fillTables(gameId);
        }
        return table;
    }

    // Read-only: no lock. The parties come from one query, so a party can't show up both seated and waiting.
    @Transactional(readOnly = true)
    public LineResponse getLine(UUID gameId) {
        Game game = games.findById(gameId).filter(Game::isActive)
                .orElseThrow(() -> new NotFoundException("Game not found"));
        return LineResponse.of(
                game,
                tables.findByGameIdAndActiveTrueOrderByName(gameId),
                parties.findWithMembers(gameId, List.of(PartyStatus.WAITING, PartyStatus.PLAYING)));
    }

    /**
     * The game lock. Public for MatchService, since reporting a result changes the line too. MANDATORY because
     * a row lock only lasts as long as its transaction: called outside one, it would be released immediately.
     * (Calls from inside this class skip the proxy, and they're always inside a transaction already.)
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public Game lockGame(UUID gameId) {
        return games.lockById(gameId).orElseThrow(() -> new NotFoundException("Game not found"));
    }

    /**
     * How every change to a line starts, once: the game lock, plus lineVersion + 1 and a LineChangedEvent.
     * If the change then fails, the rollback undoes the bump and the event is never delivered (LineBroadcaster
     * only acts after a commit), so a failed change gets no version and sends no snapshot. A call that succeeds
     * without changing anything (a repeat check-in) still bumps: same snapshot, numbered higher.
     * Public for MatchService.reportResult; MANDATORY for the same reason as lockGame.
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public Game lockForLineChange(UUID gameId) {
        Game game = lockGame(gameId);
        game.lineChanged();
        events.publishEvent(new LineChangedEvent(gameId));
        return game;
    }

    private GameTable findTable(UUID tableId) {
        return tables.findById(tableId).orElseThrow(() -> new NotFoundException("Table not found"));
    }

    private TableStatus statusOf(GameTable table) {
        return TableStatus.of(playingAt(table.getId()));
    }

    private List<QueueParty> playingAt(UUID tableId) {
        return parties.findByTableIdAndStatusOrderByJoinedAtAscIdAsc(tableId, PartyStatus.PLAYING);
    }

    private User findPartnerUser(UUID userId, UUID partnerId) {
        if (partnerId.equals(userId)) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "You can't be your own partner.");
        }
        User partner = users.findById(partnerId).orElseThrow(() -> new NotFoundException("Partner not found"));
        if (partner.getUsername() == null) {
            throw conflict("Your partner needs to set a username first.");
        }
        return partner;
    }

    private static ResponseStatusException conflict(String message) {
        return new ResponseStatusException(HttpStatus.CONFLICT, message);
    }

    private static ResponseStatusException forbidden(String message) {
        return new ResponseStatusException(HttpStatus.FORBIDDEN, message);
    }
}

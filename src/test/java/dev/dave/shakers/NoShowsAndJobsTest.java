package dev.dave.shakers;

import dev.dave.shakers.line.LineResetJob;
import dev.dave.shakers.line.LineResponse;
import dev.dave.shakers.line.LineService;
import dev.dave.shakers.line.PartnerRequest;
import dev.dave.shakers.matches.MatchAutoConfirmJob;
import dev.dave.shakers.matches.MatchResponse;
import dev.dave.shakers.matches.MatchService;
import dev.dave.shakers.matches.ReportResultRequest;
import dev.dave.shakers.users.User;
import dev.dave.shakers.users.UserRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;

import java.time.Duration;
import java.time.Instant;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.stream.Collectors;

import static dev.dave.shakers.TestSupport.assertConflict;
import static dev.dave.shakers.TestSupport.assertForbidden;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

// T14: check-in, skipping no-shows, auto-confirm and the nightly reset. Everything here depends on time, so it runs
// on a TestClock that only moves when the test moves it, and the jobs are called directly (scheduling is off).
// No @Transactional on the class: the confirm-vs-auto-confirm test needs both sides to really commit.
@SpringBootTest(properties = {
        "app.auth.jwt-secret=c2hha2Vycy10ZXN0LWp3dC1zaWduaW5nLWtleS0zMmIh",
        "app.scheduling.enabled=false"})
@Import(TestClockConfig.class)
@Testcontainers
class NoShowsAndJobsTest {

    @Container
    @ServiceConnection
    static PostgreSQLContainer postgres = new PostgreSQLContainer("postgres:16");

    @Autowired
    private TestClock clock;

    @Autowired
    private LineService lineService;

    @Autowired
    private MatchService matchService;

    @Autowired
    private MatchAutoConfirmJob matchAutoConfirmJob;

    @Autowired
    private LineResetJob lineResetJob;

    @Autowired
    private UserRepository userRepository;

    @Autowired
    private JdbcTemplate jdbc;

    private UUID poolId;
    private UUID pingPongId;
    private UUID pool1;
    private UUID pingPong1;

    // Pool 2 is off, so Pool 1 is the only Pool table and a third party has to wait
    @BeforeEach
    void clear() {
        clock.set(TestClockConfig.START);
        jdbc.update("DELETE FROM ratings");
        jdbc.update("DELETE FROM match_participants");
        jdbc.update("DELETE FROM matches");
        jdbc.update("DELETE FROM queue_party_members");
        jdbc.update("DELETE FROM queue_parties");
        jdbc.update("DELETE FROM users");
        jdbc.update("UPDATE game_tables SET active = true");
        poolId = jdbc.queryForObject("SELECT id FROM games WHERE slug = 'pool'", UUID.class);
        pingPongId = jdbc.queryForObject("SELECT id FROM games WHERE slug = 'ping-pong'", UUID.class);
        pool1 = tableId("Pool 1");
        pingPong1 = tableId("Ping Pong 1");
        lineService.setTableActive(tableId("Pool 2"), false);
    }

    // ---- check-in ----

    @Test
    void checkingInTwiceKeepsTheFirstTimeAndOnlyPlayersAtTheTableCan() {
        join("alice");
        UUID bob = join("bob");
        UUID cara = join("cara"); // waiting
        Instant firstTap = clock.instant();

        lineService.checkIn(pool1, bob);
        clock.advance(Duration.ofMinutes(1));
        LineResponse.Table table = lineService.checkIn(pool1, bob); // double-tap

        assertThat(party(table, "bob").checkedInAt()).isEqualTo(firstTap);
        assertThat(party(table, "alice").checkedInAt()).isNull();
        assertForbidden(() -> lineService.checkIn(pool1, cara));
    }

    // ---- skipping ----

    @Test
    void partyThatNeverCheckedInCanBeSkippedFromTwoMinutes() {
        UUID alice = join("alice");
        UUID bob = join("bob");
        join("cara"); // waiting
        UUID bobsParty = partyOf(bob);
        Instant bobPulledAt = pulledAt(bobsParty);

        clock.set(bobPulledAt.plus(Duration.ofSeconds(119)));
        assertThatThrownBy(() -> lineService.skip(pool1, alice, bobsParty))
                .matches(TestSupport::isConflict, "a 409 Conflict")
                .hasMessageContaining("They have 2 minutes from being called up to check in.");

        clock.set(bobPulledAt.plus(Duration.ofMinutes(2)));
        LineResponse.Table table = lineService.skip(pool1, alice, bobsParty);

        assertThat(partyStatus(bobsParty)).isEqualTo("NO_SHOW");
        assertThat(labels(table)).containsExactly("alice", "cara");
        // cara was pulled just now, so her 2 minutes start now. alice skipped, so alice is clearly here.
        assertThat(party(table, "cara").pulledAt()).isEqualTo(clock.instant());
        assertThat(party(table, "cara").checkedInAt()).isNull();
        assertThat(party(table, "alice").checkedInAt()).isEqualTo(clock.instant());
        // bob is out of line, and free to join again at the back
        lineService.join(poolId, bob, null);
    }

    @Test
    void partyThatCheckedInCanNeverBeSkipped() {
        UUID alice = join("alice");
        UUID bob = join("bob");
        UUID bobsParty = partyOf(bob);
        lineService.checkIn(pool1, bob);

        clock.advance(Duration.ofMinutes(30));

        assertThatThrownBy(() -> lineService.skip(pool1, alice, bobsParty))
                .matches(TestSupport::isConflict, "a 409 Conflict")
                .hasMessageContaining("They've checked in, so they can't be skipped.");
        assertThat(partyStatus(bobsParty)).isEqualTo("PLAYING");
    }

    @Test
    void onlyTheOtherPartyAtTheTableCanSkip() {
        UUID alice = join("alice");
        UUID bob = join("bob");
        UUID cara = join("cara"); // waiting
        clock.advance(Duration.ofMinutes(10));

        assertForbidden(() -> lineService.skip(pool1, cara, partyOf(bob)));     // not at the table
        assertForbidden(() -> lineService.skip(pool1, alice, partyOf(alice)));  // your own party
        assertConflict(() -> lineService.skip(pool1, alice, partyOf(cara)));    // not at this table (stale)
        assertThat(partyStatus(partyOf(bob))).isEqualTo("PLAYING");
    }

    @Test
    void winnerWhoStaysOnCannotBeSkipped() {
        UUID alice = join("alice");
        UUID bob = join("bob");
        UUID cara = join("cara"); // waiting
        UUID alicesParty = partyOf(alice);
        UUID carasParty = partyOf(cara);
        clock.advance(Duration.ofMinutes(15)); // nobody tapped "I'm here" during the game

        matchService.reportResult(pool1, alice, new ReportResultRequest(alicesParty, partyOf(bob))); // cara comes up
        clock.advance(Duration.ofMinutes(5));

        assertThatThrownBy(() -> lineService.skip(pool1, cara, alicesParty))
                .matches(TestSupport::isConflict, "a 409 Conflict")
                .hasMessageContaining("checked in");
        // The other way round works: cara came up 5 minutes ago and never checked in
        lineService.skip(pool1, alice, carasParty);
        assertThat(partyStatus(carasParty)).isEqualTo("NO_SHOW");
    }

    // ---- auto-confirm ----

    @Test
    void resultNobodyAnswersIsConfirmedAfter24Hours() {
        UUID alice = join("alice");
        UUID bob = join("bob");
        UUID cara = joinGame(pingPongId, "cara");
        UUID dan = joinGame(pingPongId, "dan");
        Instant t0 = clock.instant();
        UUID older = winReport(pool1, alice, bob);                         // reported at t0
        clock.set(t0.plus(Duration.ofHours(1)).plus(Duration.ofMinutes(1)));
        UUID newer = winReport(pingPong1, cara, dan);                      // reported at t0 + 1h01m

        clock.set(t0.plus(Duration.ofHours(24)).plus(Duration.ofMinutes(1)));
        matchAutoConfirmJob.autoConfirmOverdueMatches();                   // older is 24h01m old, newer 23h

        // resolved_by null is what marks an auto-confirm
        assertThat(matchRow(older)).isEqualTo("CONFIRMED, resolved_by null, version 1");
        assertThat(jdbc.queryForObject("SELECT resolved_at FROM matches WHERE id = ?", Instant.class, older))
                .isEqualTo(clock.instant());
        assertThat(elo(alice)).isEqualTo(1216);
        assertThat(elo(bob)).isEqualTo(1184);
        assertThat(matchRow(newer)).isEqualTo("PENDING, resolved_by null, version 0");
        assertThat(ratingRows(cara) + ratingRows(dan)).isZero();
        assertConflict(() -> matchService.reject(older, bob)); // too late to object
    }

    // A confirm racing the auto-confirm must apply the ratings once, not twice. The ordering is forced: bob's
    // confirm is paused at its clock read, after it has taken the game lock and loaded the match, while the job
    // starts and blocks on that same lock. When bob's confirm commits, the job gets the lock, reloads the match,
    // finds it CONFIRMED and leaves it alone.
    @Test
    void confirmRacingTheAutoConfirmAppliesTheRatingsOnce() throws Exception {
        UUID matchId = pendingMatch(poolId, pool1, "alice", "bob");
        UUID alice = userIdOf("alice");
        UUID bob = userIdOf("bob");
        clock.advance(Duration.ofHours(24).plusMinutes(1));

        TestClock.Pause pause = clock.pauseNextRead();
        ExecutorService executor = Executors.newFixedThreadPool(2);
        try {
            Future<MatchResponse> confirm = executor.submit(() -> matchService.confirm(matchId, bob));
            pause.awaitReached();
            Future<?> job = executor.submit(() -> matchAutoConfirmJob.autoConfirmOverdueMatches());
            awaitATransactionBlockedOnALock();
            pause.resume();

            confirm.get(30, TimeUnit.SECONDS);
            job.get(30, TimeUnit.SECONDS);
        } finally {
            executor.shutdownNow();
        }

        assertThat(matchRow(matchId)).isEqualTo("CONFIRMED, resolved_by " + bob + ", version 1");
        assertThat(elo(alice)).isEqualTo(1216);
        assertThat(elo(bob)).isEqualTo(1184);
    }

    @Test
    void confirmBeforeTheAutoConfirmWins() {
        UUID matchId = pendingMatch(poolId, pool1, "alice", "bob");
        UUID alice = userIdOf("alice");
        UUID bob = userIdOf("bob");
        clock.advance(Duration.ofHours(24).plusMinutes(1));

        matchService.confirm(matchId, bob);
        matchAutoConfirmJob.autoConfirmOverdueMatches();

        assertThat(matchRow(matchId)).isEqualTo("CONFIRMED, resolved_by " + bob + ", version 1");
        assertThat(elo(alice)).isEqualTo(1216);
    }

    // ---- nightly reset ----

    @Test
    void nightlyResetClosesEveryLineAndFreesEveryone() {
        UUID alice = join("alice");
        UUID bob = join("bob");
        UUID cara = join("cara");
        UUID dan = user("dan");
        lineService.join(poolId, dan, new PartnerRequest(null, "Sam"));
        UUID matchId = matchService.reportResult(pool1, alice,
                new ReportResultRequest(partyOf(alice), partyOf(bob))).matchId(); // bob DONE, cara comes up
        UUID eve = joinGame(pingPongId, "eve");
        // Now: Pool 1 alice vs cara, dan+Sam waiting, eve alone at Ping Pong 1, bob's party DONE

        lineResetJob.closeAllLines();

        assertThat(partyStatusCounts()).isEqualTo(Map.of("CLOSED", 4, "DONE", 1));
        assertThat(jdbc.queryForObject("SELECT count(*) FROM queue_party_members WHERE active", Integer.class))
                .isZero();
        assertThat(matchRow(matchId)).startsWith("PENDING"); // results aren't the line's business
        // The unique index has let go of them: the same users can join again
        for (UUID user : List.of(alice, cara, dan, eve)) {
            lineService.join(poolId, user, null);
        }
        assertThat(jdbc.queryForObject("SELECT count(*) FROM queue_parties WHERE status IN ('WAITING', 'PLAYING')",
                Integer.class)).isEqualTo(4);
    }

    // Both join the given game's line and the winner reports a win, so the match is PENDING
    private UUID pendingMatch(UUID gameId, UUID tableId, String winnerName, String loserName) {
        UUID winner = joinGame(gameId, winnerName);
        UUID loser = joinGame(gameId, loserName);
        return winReport(tableId, winner, loser);
    }

    // The winner reports, so the match is PENDING
    private UUID winReport(UUID tableId, UUID winner, UUID loser) {
        return matchService.reportResult(tableId, winner,
                new ReportResultRequest(partyOf(winner), partyOf(loser))).matchId();
    }

    private UUID user(String username) {
        User user = new User(username + "@login.cuny.edu");
        user.setUsername(username);
        return userRepository.save(user).getId();
    }

    private UUID join(String username) {
        return joinGame(poolId, username);
    }

    // One second apart, so the line order (joinedAt) is the order the test joins in
    private UUID joinGame(UUID gameId, String username) {
        UUID userId = user(username);
        lineService.join(gameId, userId, null);
        clock.advance(Duration.ofSeconds(1));
        return userId;
    }

    private UUID tableId(String name) {
        return jdbc.queryForObject("SELECT id FROM game_tables WHERE name = ?", UUID.class, name);
    }

    private UUID userIdOf(String username) {
        return jdbc.queryForObject("SELECT id FROM users WHERE username = ?", UUID.class, username);
    }

    private UUID partyOf(UUID userId) {
        return jdbc.queryForObject(
                "SELECT party_id FROM queue_party_members WHERE user_id = ? AND active", UUID.class, userId);
    }

    private String partyStatus(UUID partyId) {
        return jdbc.queryForObject("SELECT status FROM queue_parties WHERE id = ?", String.class, partyId);
    }

    private Instant pulledAt(UUID partyId) {
        return jdbc.queryForObject("SELECT pulled_at FROM queue_parties WHERE id = ?", Instant.class, partyId);
    }

    private Instant reportedAt(UUID matchId) {
        return jdbc.queryForObject("SELECT reported_at FROM matches WHERE id = ?", Instant.class, matchId);
    }

    private String matchRow(UUID matchId) {
        return jdbc.queryForObject(
                "SELECT status || ', resolved_by ' || coalesce(resolved_by::text, 'null') || ', version ' || version"
                        + " FROM matches WHERE id = ?", String.class, matchId);
    }

    private int elo(UUID userId) {
        return jdbc.queryForObject("SELECT elo FROM ratings WHERE user_id = ?", Integer.class, userId);
    }

    private int ratingRows(UUID userId) {
        return jdbc.queryForObject("SELECT count(*) FROM ratings WHERE user_id = ?", Integer.class, userId);
    }

    // Polls Postgres until some transaction is waiting on a lock (here: the job waiting for the game lock)
    private void awaitATransactionBlockedOnALock() throws InterruptedException {
        for (int i = 0; i < 200; i++) {
            if (jdbc.queryForObject("SELECT count(*) FROM pg_locks WHERE NOT granted", Integer.class) > 0) {
                return;
            }
            Thread.sleep(25);
        }
        throw new AssertionError("Nothing ever waited on a lock");
    }

    private Map<String, Integer> partyStatusCounts() {
        Map<String, Integer> counts = new HashMap<>();
        jdbc.query("SELECT status, count(*) FROM queue_parties GROUP BY status",
                rs -> {
                    counts.put(rs.getString(1), rs.getInt(2));
                });
        return counts;
    }

    private static LineResponse.Party party(LineResponse.Table table, String username) {
        return table.parties().stream()
                .filter(party -> party.members().stream().anyMatch(member -> username.equals(member.username())))
                .findFirst()
                .orElseThrow();
    }

    private static List<String> labels(LineResponse.Table table) {
        return table.parties().stream()
                .map(party -> party.members().stream()
                        .map(member -> member.username() != null ? member.username() : member.guestName())
                        .sorted()
                        .collect(Collectors.joining("+")))
                .toList();
    }
}

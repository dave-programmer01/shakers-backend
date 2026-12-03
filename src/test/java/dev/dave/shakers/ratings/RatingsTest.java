package dev.dave.shakers.ratings;

import dev.dave.shakers.TestClock;
import dev.dave.shakers.TestClockConfig;
import dev.dave.shakers.line.LineService;
import dev.dave.shakers.line.PartnerRequest;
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
import java.util.List;
import java.util.UUID;

import static dev.dave.shakers.TestSupport.runAtOnce;
import static org.assertj.core.api.Assertions.assertThat;

// T16. No @Transactional on the class: the concurrent confirms have to really commit. Pool 2 is off, so
// whoever joins after the first two waits, and comes up to Pool 1 to play the winner.
@SpringBootTest(properties = {
        "app.auth.jwt-secret=c2hha2Vycy10ZXN0LWp3dC1zaWduaW5nLWtleS0zMmIh",
        "app.scheduling.enabled=false"})
@Import(TestClockConfig.class)
@Testcontainers
class RatingsTest {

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
    private UserRepository userRepository;

    @Autowired
    private JdbcTemplate jdbc;

    private UUID poolId;
    private UUID pool1;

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
        pool1 = tableId("Pool 1");
        lineService.setTableActive(tableId("Pool 2"), false);
    }

    @Test
    void confirmedSinglesMatchMovesBothRatingsBy16() {
        UUID alice = join("alice");
        UUID bob = join("bob");
        Instant playedAt = clock.instant();
        UUID matchId = winReport(alice, bob);
        clock.advance(Duration.ofHours(3)); // bob confirms later that evening

        matchService.confirm(matchId, bob);

        assertThat(rating(alice)).isEqualTo("SINGLES elo=1216 wins=1 losses=0 streak=1 best=1");
        assertThat(rating(bob)).isEqualTo("SINGLES elo=1184 wins=0 losses=1 streak=0 best=0");
        // When they played, not when it was confirmed
        assertThat(lastPlayedAt(alice)).isEqualTo(playedAt);
        assertThat(lastPlayedAt(bob)).isEqualTo(playedAt);
    }

    @Test
    void streaksGrowWithEachWinAndResetOnALoss() {
        UUID alice = join("alice");
        UUID bob = join("bob");
        UUID cara = join("cara");
        UUID dan = join("dan");

        matchService.confirm(winReport(alice, bob), bob);    // 1200 beats 1200: 16   -> alice 1216
        matchService.confirm(winReport(alice, cara), cara);  // 1216 beats 1200: 15   -> alice 1231
        matchService.confirm(winReport(dan, alice), alice);  // 1200 beats 1231: 17   -> alice 1214

        assertThat(rating(alice)).isEqualTo("SINGLES elo=1214 wins=2 losses=1 streak=0 best=2");
        assertThat(rating(dan)).isEqualTo("SINGLES elo=1217 wins=1 losses=0 streak=1 best=1");
    }

    @Test
    void doublesMovesAllFourPlayersByTheSameDelta() {
        UUID alice = user("alice");
        UUID eve = user("eve");
        lineService.join(poolId, alice, new PartnerRequest(eve, null));
        UUID bob = user("bob");
        UUID dan = user("dan");
        lineService.join(poolId, bob, new PartnerRequest(dan, null));

        matchService.confirm(winReport(alice, bob), dan);

        assertThat(List.of(rating(alice), rating(eve)))
                .containsOnly("DOUBLES elo=1216 wins=1 losses=0 streak=1 best=1");
        assertThat(List.of(rating(bob), rating(dan)))
                .containsOnly("DOUBLES elo=1184 wins=0 losses=1 streak=0 best=0");
    }

    @Test
    void unratedMatchCreatesNoRatingRows() {
        UUID alice = user("alice");
        lineService.join(poolId, alice, new PartnerRequest(null, "Sam"));
        UUID bob = user("bob");
        lineService.join(poolId, bob, new PartnerRequest(user("dan"), null));

        winReport(alice, bob); // a guest is playing: CONFIRMED straight away, unrated

        assertThat(jdbc.queryForObject("SELECT count(*) FROM ratings", Integer.class)).isZero();
    }

    // The markConfirmed fix: results that confirm themselves when reported go through the ratings too
    @Test
    void loserReportAndForfeitAreBothRated() {
        UUID alice = join("alice");
        UUID bob = join("bob");
        UUID cara = join("cara");

        lossReport(bob, alice);   // bob reports his own loss after the game
        lossReport(cara, alice);  // cara came up and walks away straight away: a forfeit is the same report

        assertThat(rating(alice)).isEqualTo("SINGLES elo=1231 wins=2 losses=0 streak=2 best=2");
        assertThat(rating(bob)).isEqualTo("SINGLES elo=1184 wins=0 losses=1 streak=0 best=0");
        assertThat(rating(cara)).isEqualTo("SINGLES elo=1185 wins=0 losses=1 streak=0 best=0");
    }

    // alice already has a rating. Her matches against cara and dan are confirmed at the same moment: without
    // the game lock, both confirms would read alice at 1216 and the second save would wipe out the first.
    @Test
    void twoMatchesForTheSamePlayerConfirmedAtOnceBothCount() throws Exception {
        UUID alice = join("alice");
        UUID bob = join("bob");
        UUID cara = join("cara");
        UUID dan = join("dan");
        matchService.confirm(winReport(alice, bob), bob);    // alice 1216
        UUID againstCara = winReport(alice, cara);            // dan comes up
        UUID againstDan = winReport(alice, dan);

        List<Throwable> failures = runAtOnce(List.of(
                () -> matchService.confirm(againstCara, cara),
                () -> matchService.confirm(againstDan, dan)));

        assertThat(failures).isEmpty();
        // 1216 beats 1200: 15, then 1231 beats 1200: 15, whichever goes first
        assertThat(rating(alice)).isEqualTo("SINGLES elo=1246 wins=3 losses=0 streak=3 best=3");
        assertThat(List.of(rating(cara), rating(dan))).containsOnly("SINGLES elo=1185 wins=0 losses=1 streak=0 best=0");
    }

    // Neither of alice's matches has been confirmed yet, so both confirms want to create her rating row.
    // Under the game lock a plain get-or-create is safe: the second one finds the row the first created.
    @Test
    void firstEverMatchesConfirmedAtOnceCreateOneRatingRow() throws Exception {
        UUID alice = join("alice");
        UUID bob = join("bob");
        UUID cara = join("cara");
        UUID againstBob = winReport(alice, bob);
        UUID againstCara = winReport(alice, cara);

        List<Throwable> failures = runAtOnce(List.of(
                () -> matchService.confirm(againstBob, bob),
                () -> matchService.confirm(againstCara, cara)));

        assertThat(failures).isEmpty();
        assertThat(rating(alice)).isEqualTo("SINGLES elo=1231 wins=2 losses=0 streak=2 best=2");
    }

    private UUID user(String username) {
        User user = new User(username + "@login.cuny.edu");
        user.setUsername(username);
        return userRepository.save(user).getId();
    }

    // One second apart, so the line order (joinedAt) is the order the test joins in
    private UUID join(String username) {
        UUID userId = user(username);
        lineService.join(poolId, userId, null);
        clock.advance(Duration.ofSeconds(1));
        return userId;
    }

    // The winner reports, so the match is PENDING until the loser confirms
    private UUID winReport(UUID winner, UUID loser) {
        UUID matchId = matchService.reportResult(pool1, winner,
                new ReportResultRequest(partyOf(winner), partyOf(loser))).matchId();
        clock.advance(Duration.ofMinutes(15));
        return matchId;
    }

    // The loser reports, so the match is CONFIRMED straight away
    private void lossReport(UUID loser, UUID winner) {
        matchService.reportResult(pool1, loser, new ReportResultRequest(partyOf(winner), partyOf(loser)));
        clock.advance(Duration.ofMinutes(15));
    }

    private UUID tableId(String name) {
        return jdbc.queryForObject("SELECT id FROM game_tables WHERE name = ?", UUID.class, name);
    }

    private UUID partyOf(UUID userId) {
        return jdbc.queryForObject(
                "SELECT party_id FROM queue_party_members WHERE user_id = ? AND active", UUID.class, userId);
    }

    // The user's only rating row, in one line
    private String rating(UUID userId) {
        return jdbc.queryForObject("""
                SELECT format || ' elo=' || elo || ' wins=' || wins || ' losses=' || losses
                       || ' streak=' || current_streak || ' best=' || best_streak
                FROM ratings WHERE user_id = ?""", String.class, userId);
    }

    private Instant lastPlayedAt(UUID userId) {
        return jdbc.queryForObject("SELECT last_played_at FROM ratings WHERE user_id = ?", Instant.class, userId);
    }
}

package dev.dave.shakers.ratings;

import dev.dave.shakers.TestClock;
import dev.dave.shakers.TestClockConfig;
import dev.dave.shakers.common.NotFoundException;
import dev.dave.shakers.line.LineService;
import dev.dave.shakers.matches.MatchFormat;
import dev.dave.shakers.matches.MatchResponse;
import dev.dave.shakers.matches.MatchService;
import dev.dave.shakers.matches.MatchStatus;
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
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.Comparator;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

// T17. Most tests insert rating rows directly, to get exact Elo values, ties and last-played dates.
@SpringBootTest(properties = {
        "app.auth.jwt-secret=c2hha2Vycy10ZXN0LWp3dC1zaWduaW5nLWtleS0zMmIh",
        "app.scheduling.enabled=false"})
@Import(TestClockConfig.class)
@Testcontainers
class LeaderboardTest {

    @Container
    @ServiceConnection
    static PostgreSQLContainer postgres = new PostgreSQLContainer("postgres:16");

    @Autowired
    private TestClock clock;

    @Autowired
    private RatingService ratingService;

    @Autowired
    private LineService lineService;

    @Autowired
    private MatchService matchService;

    @Autowired
    private UserRepository userRepository;

    @Autowired
    private JdbcTemplate jdbc;

    private UUID poolId;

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
    }

    @Test
    void playersInactiveFor30DaysAreLeftOutButKeepTheirRating() {
        rated("ann", "SINGLES", 1300, 4, Duration.ofDays(1));
        UUID ben = rated("ben", "SINGLES", 1350, 9, Duration.ofDays(31)); // best rating, but hasn't played in a month
        rated("cal", "SINGLES", 1200, 2, Duration.ofDays(29));

        assertThat(board(MatchFormat.SINGLES)).containsExactly("1 ann 1300", "2 cal 1200");
        assertThat(jdbc.queryForObject("SELECT elo FROM ratings WHERE user_id = ?", Integer.class, ben)).isEqualTo(1350);
        assertThat(ratingService.profile(ben).ratings()).extracting(ProfileResponse.GameRating::elo).containsExactly(1350);
    }

    @Test
    void equalEloSharesARankAndTheNextRankIsSkipped() {
        rated("ann", "SINGLES", 1300, 1, Duration.ofDays(1));
        rated("ben", "SINGLES", 1250, 5, Duration.ofDays(1));
        rated("cal", "SINGLES", 1250, 9, Duration.ofDays(1)); // same Elo as ben, more wins: listed first
        rated("dee", "SINGLES", 1200, 3, Duration.ofDays(1));

        assertThat(board(MatchFormat.SINGLES)).containsExactly("1 ann 1300", "2 cal 1250", "2 ben 1250", "4 dee 1200");
        LeaderboardEntry cal = ratingService.leaderboard(poolId, MatchFormat.SINGLES).get(1);
        assertThat(cal).isEqualTo(new LeaderboardEntry(2, userIdOf("cal"), "cal", 1250, 9, 0, 0, 0));
    }

    @Test
    void singlesAndDoublesBoardsDoNotMix() {
        rated("ann", "SINGLES", 1300, 1, Duration.ofDays(1));
        rated("ben", "DOUBLES", 1400, 1, Duration.ofDays(1));

        assertThat(board(MatchFormat.SINGLES)).containsExactly("1 ann 1300");
        assertThat(board(MatchFormat.DOUBLES)).containsExactly("1 ben 1400");
    }

    @Test
    void boardStopsAtTheTop100() {
        for (int i = 1; i <= 105; i++) {
            rated("p" + i, "SINGLES", 1000 + i, 1, Duration.ofDays(1));
        }

        List<LeaderboardEntry> board = ratingService.leaderboard(poolId, MatchFormat.SINGLES);

        assertThat(board).hasSize(100);
        assertThat(board.getFirst().username()).isEqualTo("p105");
        assertThat(board.getLast().rank()).isEqualTo(100);
    }

    @Test
    void unknownGameHasNoLeaderboard() {
        assertThatThrownBy(() -> ratingService.leaderboard(UUID.randomUUID(), MatchFormat.SINGLES))
                .isInstanceOf(NotFoundException.class);
    }

    @Test
    void userWithNoRatingsGetsAProfileWithEmptyLists() {
        UUID newcomer = user("newcomer");

        ProfileResponse profile = ratingService.profile(newcomer);

        assertThat(profile.username()).isEqualTo("newcomer");
        assertThat(profile.ratings()).isEmpty();
        assertThat(profile.recentMatches()).isEmpty();
    }

    // 12 confirmed matches and 1 pending: the profile shows the 10 newest confirmed ones
    @Test
    void profileShowsRatingsAndTheLast10ConfirmedMatches() {
        lineService.setTableActive(tableId("Pool 2"), false);
        UUID alice = user("alice");
        UUID bob = user("bob");
        lineService.join(poolId, alice, null);
        for (int i = 0; i < 12; i++) {
            lineService.join(poolId, bob, null);  // bob comes back up to Pool 1 against alice
            clock.advance(Duration.ofMinutes(10));
            matchService.reportResult(tableId("Pool 1"), bob,
                    new ReportResultRequest(partyOf(alice), partyOf(bob))); // bob reports his loss: CONFIRMED
        }
        lineService.join(poolId, bob, null);
        clock.advance(Duration.ofMinutes(10));
        UUID pending = matchService.reportResult(tableId("Pool 1"), alice,
                new ReportResultRequest(partyOf(alice), partyOf(bob))).matchId();

        ProfileResponse profile = ratingService.profile(alice);

        assertThat(profile.ratings()).singleElement().satisfies(rating -> {
            assertThat(rating.gameName()).isEqualTo("Pool");
            assertThat(rating.format()).isEqualTo(MatchFormat.SINGLES);
            assertThat(rating.wins()).isEqualTo(12);
            assertThat(rating.bestStreak()).isEqualTo(12);
        });
        assertThat(profile.recentMatches()).hasSize(10)
                .allMatch(match -> match.status() == MatchStatus.CONFIRMED)
                .noneMatch(match -> match.id().equals(pending))
                .isSortedAccordingTo(Comparator.comparing(MatchResponse::reportedAt).reversed());
        Instant newestConfirmed = jdbc.queryForObject(
                "SELECT max(reported_at) FROM matches WHERE status = 'CONFIRMED'", Instant.class);
        assertThat(profile.recentMatches().getFirst().reportedAt()).isEqualTo(newestConfirmed);
    }

    // "rank username elo", one per entry
    private List<String> board(MatchFormat format) {
        return ratingService.leaderboard(poolId, format).stream()
                .map(entry -> entry.rank() + " " + entry.username() + " " + entry.elo())
                .toList();
    }

    private UUID rated(String username, String format, int elo, int wins, Duration lastPlayedAgo) {
        UUID userId = user(username);
        jdbc.update("""
                        INSERT INTO ratings (user_id, game_id, format, elo, wins, last_played_at)
                        VALUES (?, ?, ?, ?, ?, ?)""",
                userId, poolId, format, elo, wins,
                OffsetDateTime.ofInstant(clock.instant().minus(lastPlayedAgo), ZoneOffset.UTC));
        return userId;
    }

    private UUID user(String username) {
        User user = new User(username + "@login.cuny.edu");
        user.setUsername(username);
        return userRepository.save(user).getId();
    }

    private UUID userIdOf(String username) {
        return jdbc.queryForObject("SELECT id FROM users WHERE username = ?", UUID.class, username);
    }

    private UUID tableId(String name) {
        return jdbc.queryForObject("SELECT id FROM game_tables WHERE name = ?", UUID.class, name);
    }

    private UUID partyOf(UUID userId) {
        return jdbc.queryForObject(
                "SELECT party_id FROM queue_party_members WHERE user_id = ? AND active", UUID.class, userId);
    }
}

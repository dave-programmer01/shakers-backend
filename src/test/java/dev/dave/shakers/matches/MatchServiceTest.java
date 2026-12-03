package dev.dave.shakers.matches;

import dev.dave.shakers.TestSupport;
import dev.dave.shakers.line.LineResponse;
import dev.dave.shakers.line.LineService;
import dev.dave.shakers.line.PartnerRequest;
import dev.dave.shakers.line.TableStatus;
import dev.dave.shakers.users.User;
import dev.dave.shakers.users.UserRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.jdbc.core.JdbcTemplate;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;

import java.util.List;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.stream.Collectors;

import static dev.dave.shakers.TestSupport.assertBadRequest;
import static dev.dave.shakers.TestSupport.assertConflict;
import static dev.dave.shakers.TestSupport.assertForbidden;
import static dev.dave.shakers.TestSupport.runAtOnce;
import static org.assertj.core.api.Assertions.assertThat;

// No @Transactional on this class, for the same reason as LineServiceTest: the concurrent tests need every
// call to commit on its own. @BeforeEach clears the tables instead.
@SpringBootTest(properties = {
        "app.auth.jwt-secret=c2hha2Vycy10ZXN0LWp3dC1zaWduaW5nLWtleS0zMmIh",
        "app.scheduling.enabled=false"})
@Testcontainers
class MatchServiceTest {

    @Container
    @ServiceConnection
    static PostgreSQLContainer postgres = new PostgreSQLContainer("postgres:16");

    @Autowired
    private MatchService matchService;

    @Autowired
    private LineService lineService;

    @Autowired
    private UserRepository userRepository;

    @Autowired
    private JdbcTemplate jdbc;

    private UUID poolId;
    private UUID pool1;

    // Every game here is on Pool 1 (Pool 2 is switched off), so the next party in line always comes up to Pool 1
    @BeforeEach
    void clear() {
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
    void winnerReportsAndTheMatchWaitsForTheLoser() {
        UUID alice = join("alice");
        UUID bob = join("bob");
        join("cara");
        UUID aliceParty = partyOf(alice);
        UUID bobParty = partyOf(bob);

        ReportResultResponse result = matchService.reportResult(pool1, alice, new ReportResultRequest(aliceParty, bobParty));

        assertThat(result.matchStatus()).isEqualTo(MatchStatus.PENDING);
        assertThat(partyStatus(bobParty)).isEqualTo("DONE");
        assertThat(partyStatus(aliceParty)).isEqualTo("PLAYING");
        // Winner stays, and cara came up from the line
        assertThat(result.table().status()).isEqualTo(TableStatus.IN_PLAY);
        assertThat(labels(result.table())).containsExactly("alice", "cara");

        assertThat(matchService.pendingFor(alice)).isEmpty();
        List<MatchResponse> bobsPending = matchService.pendingFor(bob);
        assertThat(bobsPending).hasSize(1);
        MatchResponse match = bobsPending.getFirst();
        assertThat(match.id()).isEqualTo(result.matchId());
        assertThat(match.format()).isEqualTo(MatchFormat.SINGLES);
        assertThat(match.rated()).isTrue();
        assertThat(match.participants())
                .extracting(p -> p.username() + " " + p.side() + " " + p.result())
                .containsExactly("alice A WIN", "bob B LOSS");

        // bob's party is over, so bob can get back in line
        lineService.join(poolId, bob, null);
    }

    // The forfeit path: walking away mid-game is reporting your own loss
    @Test
    void loserReportingIsConfirmedStraightAway() {
        UUID alice = join("alice");
        UUID bob = join("bob");
        join("cara");
        UUID bobParty = partyOf(bob);

        ReportResultResponse result = matchService.reportResult(pool1, bob, new ReportResultRequest(partyOf(alice), bobParty));

        assertThat(result.matchStatus()).isEqualTo(MatchStatus.CONFIRMED);
        assertThat(resolvedBy(result.matchId())).isEqualTo(bob);
        assertThat(partyStatus(bobParty)).isEqualTo("DONE");
        assertThat(labels(result.table())).containsExactly("alice", "cara");
        assertThat(matchService.pendingFor(bob)).isEmpty();
    }

    @Test
    void matchWithAGuestIsConfirmedAndUnrated() {
        UUID alice = user("alice");
        lineService.join(poolId, alice, new PartnerRequest(null, "Sam"));
        UUID bob = user("bob");
        lineService.join(poolId, bob, new PartnerRequest(user("dan"), null));

        // The winner reports, which would be PENDING if not for the guest
        ReportResultResponse result = matchService.reportResult(pool1, alice,
                new ReportResultRequest(partyOf(alice), partyOf(bob)));

        assertThat(result.matchStatus()).isEqualTo(MatchStatus.CONFIRMED);
        assertThat(jdbc.queryForObject("SELECT format || ' rated=' || rated FROM matches WHERE id = ?",
                String.class, result.matchId())).isEqualTo("DOUBLES rated=false");
        assertThat(jdbc.queryForList("""
                SELECT coalesce(u.username, p.guest_name) || ' ' || p.result
                FROM match_participants p LEFT JOIN users u ON u.id = p.user_id
                WHERE p.match_id = ?""", String.class, result.matchId()))
                .containsExactlyInAnyOrder("alice WIN", "Sam WIN", "bob LOSS", "dan LOSS");
        assertThat(matchService.pendingFor(bob)).isEmpty();
    }

    @Test
    void loserConfirmsAndNobodyElseCan() {
        UUID alice = join("alice");
        UUID bob = join("bob");
        UUID matchId = matchService.reportResult(pool1, alice,
                new ReportResultRequest(partyOf(alice), partyOf(bob))).matchId();

        assertForbidden(() -> matchService.confirm(matchId, alice)); // the winner
        MatchResponse confirmed = matchService.confirm(matchId, bob);

        assertThat(confirmed.status()).isEqualTo(MatchStatus.CONFIRMED);
        assertThat(confirmed.resolvedBy()).isEqualTo(bob);
        assertThat(confirmed.resolvedAt()).isNotNull();
        assertConflict(() -> matchService.confirm(matchId, bob)); // a second time
        assertConflict(() -> matchService.reject(matchId, bob));
        assertThat(matchService.pendingFor(bob)).isEmpty();
    }

    @Test
    void loserCanRejectInstead() {
        UUID alice = join("alice");
        UUID bob = join("bob");
        UUID matchId = matchService.reportResult(pool1, alice,
                new ReportResultRequest(partyOf(alice), partyOf(bob))).matchId();

        MatchResponse rejected = matchService.reject(matchId, bob);

        assertThat(rejected.status()).isEqualTo(MatchStatus.REJECTED);
        assertThat(rejected.resolvedBy()).isEqualTo(bob);
        assertConflict(() -> matchService.confirm(matchId, bob));
    }

    // Exactly one confirm may go through, or the ratings would be applied twice. The game lock makes the second
    // wait, then find the match already CONFIRMED; @Version on Match is the backup if that rule is ever skipped.
    @Test
    void doublesLosersConfirmingAtOnceConfirmOnce() throws Exception {
        UUID alice = user("alice");
        lineService.join(poolId, alice, new PartnerRequest(user("eve"), null));
        UUID bob = user("bob");
        UUID dan = user("dan");
        lineService.join(poolId, bob, new PartnerRequest(dan, null));
        UUID matchId = matchService.reportResult(pool1, alice,
                new ReportResultRequest(partyOf(alice), partyOf(bob))).matchId();

        List<Throwable> failures = runAtOnce(List.of(
                () -> matchService.confirm(matchId, bob),
                () -> matchService.confirm(matchId, dan)));

        System.out.println("Two losers confirm at once. Failures: "
                + failures.stream().map(e -> e.getClass().getSimpleName()).toList());
        assertThat(failures).hasSize(1).allMatch(TestSupport::isConflict);
        assertThat(jdbc.queryForObject("SELECT status FROM matches WHERE id = ?", String.class, matchId))
                .isEqualTo("CONFIRMED");
    }

    // Winners stay at the table, so a second "we won" (a double-tap, or both doubles winners reporting) arrives
    // after the next party has come up. It must not score a game against them.
    @Test
    void secondReportOfTheSameGameIsRejectedAsStale() throws Exception {
        UUID alice = user("alice");
        UUID eve = user("eve");
        lineService.join(poolId, alice, new PartnerRequest(eve, null));
        UUID bob = user("bob");
        lineService.join(poolId, bob, new PartnerRequest(user("dan"), null));
        UUID fay = user("fay");
        lineService.join(poolId, fay, new PartnerRequest(user("gus"), null)); // waiting
        ReportResultRequest weWon = new ReportResultRequest(partyOf(alice), partyOf(bob));

        List<Throwable> failures = runAtOnce(List.<Callable<?>>of(
                () -> matchService.reportResult(pool1, alice, weWon),
                () -> matchService.reportResult(pool1, eve, weWon)));

        assertThat(failures).hasSize(1).allMatch(TestSupport::isConflict);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM matches", Integer.class)).isEqualTo(1);
        assertThat(partyStatus(partyOf(fay))).isEqualTo("PLAYING");
        assertThat(labels(lineService.getLine(poolId).tables().getFirst())).containsExactly("alice+eve", "fay+gus");
    }

    @Test
    void reportNeedsAGameInPlayAndAPlayerAtTheTable() {
        UUID alice = join("alice"); // alone at Pool 1: WAITING_FOR_OPPONENT
        UUID aliceParty = partyOf(alice);
        assertConflict(() -> matchService.reportResult(pool1, alice, new ReportResultRequest(aliceParty, UUID.randomUUID())));

        UUID bob = join("bob");
        UUID cara = join("cara"); // waiting, not playing
        UUID bobParty = partyOf(bob);
        assertForbidden(() -> matchService.reportResult(pool1, cara, new ReportResultRequest(aliceParty, bobParty)));
        assertBadRequest(() -> matchService.reportResult(pool1, alice, new ReportResultRequest(UUID.randomUUID(), bobParty)));
        assertBadRequest(() -> matchService.reportResult(pool1, alice, new ReportResultRequest(aliceParty, aliceParty)));
        assertThat(jdbc.queryForObject("SELECT count(*) FROM matches", Integer.class)).isZero();
    }

    private UUID user(String username) {
        User user = new User(username + "@login.cuny.edu");
        user.setUsername(username);
        return userRepository.save(user).getId();
    }

    private UUID join(String username) {
        UUID userId = user(username);
        lineService.join(poolId, userId, null);
        return userId;
    }

    private UUID tableId(String name) {
        return jdbc.queryForObject("SELECT id FROM game_tables WHERE name = ?", UUID.class, name);
    }

    private UUID partyOf(UUID userId) {
        return jdbc.queryForObject(
                "SELECT party_id FROM queue_party_members WHERE user_id = ? AND active", UUID.class, userId);
    }

    private String partyStatus(UUID partyId) {
        return jdbc.queryForObject("SELECT status FROM queue_parties WHERE id = ?", String.class, partyId);
    }

    private UUID resolvedBy(UUID matchId) {
        return jdbc.queryForObject("SELECT resolved_by FROM matches WHERE id = ?", UUID.class, matchId);
    }

    // "alice", or "alice+eve" for a pair (member names sorted, since members have no order)
    private static List<String> labels(LineResponse.Table table) {
        return table.parties().stream()
                .map(party -> party.members().stream()
                        .map(member -> member.username() != null ? member.username() : member.guestName())
                        .sorted()
                        .collect(Collectors.joining("+")))
                .toList();
    }
}

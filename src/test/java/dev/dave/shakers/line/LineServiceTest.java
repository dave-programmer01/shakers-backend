package dev.dave.shakers.line;

import dev.dave.shakers.TestSupport;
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

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.stream.Collectors;
import java.util.stream.IntStream;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static dev.dave.shakers.TestSupport.assertConflict;
import static dev.dave.shakers.TestSupport.assertForbidden;
import static dev.dave.shakers.TestSupport.runAtOnce;

// No @Transactional on this class. Every LineService call has to commit on its own: inside one shared,
// rolled-back test transaction the concurrent joins would never really compete for the game lock, and the
// concurrency test would pass even with broken locking. @BeforeEach clears the line instead.
@SpringBootTest(properties = {
        "app.auth.jwt-secret=c2hha2Vycy10ZXN0LWp3dC1zaWduaW5nLWtleS0zMmIh",
        "app.scheduling.enabled=false"})
@Testcontainers
class LineServiceTest {

    @Container
    @ServiceConnection
    static PostgreSQLContainer postgres = new PostgreSQLContainer("postgres:16");

    @Autowired
    private LineService lineService;

    @Autowired
    private UserRepository userRepository;

    @Autowired
    private JdbcTemplate jdbc;

    private UUID poolId;
    private UUID pingPongId;

    @BeforeEach
    void clearLine() {
        jdbc.update("DELETE FROM queue_party_members");
        jdbc.update("DELETE FROM queue_parties");
        jdbc.update("DELETE FROM users");
        jdbc.update("UPDATE game_tables SET active = true");
        poolId = jdbc.queryForObject("SELECT id FROM games WHERE slug = 'pool'", UUID.class);
        pingPongId = jdbc.queryForObject("SELECT id FROM games WHERE slug = 'ping-pong'", UUID.class);
    }

    // ---- T9 + T10: joining, leaving, filling tables ----

    @Test
    void partiesAreSeatedInJoinOrder() {
        join("alice");
        join("bob");
        join("cara");

        LineResponse line = lineService.getLine(poolId);
        assertThat(table(line, "Pool 1").status()).isEqualTo(TableStatus.IN_PLAY);
        assertThat(labels(table(line, "Pool 1").parties())).containsExactly("alice", "bob");
        assertThat(table(line, "Pool 2").status()).isEqualTo(TableStatus.WAITING_FOR_OPPONENT);
        assertThat(labels(table(line, "Pool 2").parties())).containsExactly("cara");
        assertThat(line.waiting()).isEmpty();
    }

    @Test
    void joiningNeedsAUsernameForYouAndForAUserPartner() {
        UUID nameless = userWithoutUsername("nameless");
        UUID alice = user("alice");

        assertThatThrownBy(() -> lineService.join(poolId, nameless, null))
                .matches(TestSupport::isConflict, "a 409 Conflict")
                .hasMessageContaining("Set a username first.");
        assertConflict(() -> lineService.join(poolId, alice, new PartnerRequest(nameless, null)));
        assertThat(partyCount()).isZero();
    }

    @Test
    void waitingPartyLeavesAndEveryoneBehindMovesUp() {
        Stream.of("p1", "p2", "p3", "p4").forEach(this::join); // both Pool tables full
        join("dana");
        UUID eli = join("eli");
        join("fay");
        assertThat(waitingLine()).containsExactly("1 dana", "2 eli", "3 fay");

        lineService.leave(poolId, eli);

        assertThat(waitingLine()).containsExactly("1 dana", "2 fay");
        // Leaving deactivated eli's membership, so the unique index lets eli back in, at the end
        lineService.join(poolId, eli, null);
        assertThat(waitingLine()).containsExactly("1 dana", "2 fay", "3 eli");
    }

    @Test
    void partyAloneAtATableCanLeave() {
        UUID alice = join("alice");

        lineService.leave(poolId, alice);

        LineResponse.Table pool1 = table(lineService.getLine(poolId), "Pool 1");
        assertThat(pool1.status()).isEqualTo(TableStatus.OPEN);
        assertThat(pool1.parties()).isEmpty();
    }

    @Test
    void partyInPlayCannotLeave() {
        UUID alice = join("alice");
        join("bob");

        assertConflict(() -> lineService.leave(poolId, alice));
        assertThat(labels(table(lineService.getLine(poolId), "Pool 1").parties())).containsExactly("alice", "bob");
    }

    @Test
    void userCannotBeInTwoPartiesAtOnce() {
        UUID alice = join("alice");
        UUID bob = user("bob");

        assertConflict(() -> lineService.join(poolId, alice, null));      // double-tap
        assertConflict(() -> lineService.join(pingPongId, alice, null));  // another game's line
        assertConflict(() -> lineService.join(poolId, bob, new PartnerRequest(alice, null))); // as a partner
        assertThat(partyCount()).isEqualTo(1);
    }

    @Test
    void doubleTapAtTheSameInstantCreatesOneParty() throws Exception {
        UUID alice = user("alice");

        // Two taps on Pool (serialized by the Pool lock) and one on Ping Pong (a different lock,
        // so only the unique index can stop it)
        List<Throwable> failures = runAtOnce(List.of(
                () -> lineService.join(poolId, alice, null),
                () -> lineService.join(poolId, alice, null),
                () -> lineService.join(pingPongId, alice, null)));

        assertThat(failures).hasSize(2).allMatch(TestSupport::isConflict);
        assertThat(partyCount()).isEqualTo(1);
    }

    @Test
    void tenUsersJoiningAtOnceNeverOverfillATable() throws Exception {
        List<UUID> racers = IntStream.rangeClosed(1, 10).mapToObj(i -> user("racer" + i)).toList();

        List<Throwable> failures = runAtOnce(racers.stream()
                .<Callable<?>>map(userId -> () -> lineService.join(poolId, userId, null))
                .toList());
        assertThat(failures).isEmpty();

        // Checked straight in the database, not through the code under test
        List<Integer> partiesPerTable = jdbc.queryForList(
                "SELECT count(*) FROM queue_parties WHERE status = 'PLAYING' GROUP BY table_id", Integer.class);
        assertThat(partiesPerTable).allSatisfy(parties -> assertThat(parties).isLessThanOrEqualTo(2));
        assertThat(statusCounts()).isEqualTo(Map.of("PLAYING", 4, "WAITING", 6));

        LineResponse line = lineService.getLine(poolId);
        List<UUID> seated = line.tables().stream()
                .flatMap(table -> table.parties().stream())
                .map(LineResponse.Party::partyId)
                .toList();
        List<UUID> waiting = line.waiting().stream().map(LineResponse.Party::partyId).toList();
        assertThat(seated).hasSize(4).doesNotHaveDuplicates().doesNotContainAnyElementsOf(waiting);
        assertThat(waiting).hasSize(6).doesNotHaveDuplicates();
        assertThat(line.waiting()).extracting(LineResponse.Party::position).containsExactly(1, 2, 3, 4, 5, 6);

        System.out.println("Pool line after 10 simultaneous joins:");
        line.tables().forEach(table ->
                System.out.printf("  %-7s %-21s %s%n", table.name(), table.status(), labels(table.parties())));
        line.waiting().forEach(party -> System.out.printf("  waiting #%d  %s%n", party.position(), label(party)));
    }

    // X joins Pool with Y while Y joins Ping Pong with X. Different games, so no shared lock: only the
    // id-ordered member inserts keep this from deadlocking. Not proof, but 50 rounds without anything
    // other than a 409 is cheap evidence.
    @Test
    void partnersJoiningEachOtherInTwoGamesNeverDeadlock() throws Exception {
        for (int round = 1; round <= 50; round++) {
            UUID x = user("crossx" + round);
            UUID y = user("crossy" + round);

            List<Throwable> failures = runAtOnce(List.of(
                    () -> lineService.join(poolId, x, new PartnerRequest(y, null)),
                    () -> lineService.join(pingPongId, y, new PartnerRequest(x, null))));

            assertThat(failures).as("round %d", round).hasSize(1).allMatch(TestSupport::isConflict);
        }
    }

    @Test
    void reactivatingATableSeatsTheLine() {
        UUID pool1 = tableId("Pool 1");
        UUID pool2 = tableId("Pool 2");
        lineService.setTableActive(pool2, false);
        join("alice");
        join("bob");
        join("cara");
        assertThat(waitingLine()).containsExactly("1 cara");

        lineService.setTableActive(pool2, true);

        LineResponse line = lineService.getLine(poolId);
        assertThat(labels(table(line, "Pool 2").parties())).containsExactly("cara");
        assertThat(line.waiting()).isEmpty();
        // A table with players on it can't be deactivated
        assertConflict(() -> lineService.setTableActive(pool1, false));
    }

    // ---- T11: filling the short side ----

    @Test
    void partnerSuggestionIsTheOldestWaitingSoloSkippingPairs() {
        UUID pool1 = needsPartnerOnPool1();
        assertThat(lineService.suggestPartner(pool1).suggestion()).isNull(); // nobody waiting yet

        lineService.join(poolId, user("cara"), new PartnerRequest(null, "Max")); // waiting pair: skipped
        join("dan");
        join("eve");

        LineResponse.Party suggestion = lineService.suggestPartner(pool1).suggestion();
        assertThat(label(suggestion)).isEqualTo("dan");
        assertThat(suggestion.position()).isEqualTo(2);
    }

    // The flush-order test: without flushing after ending dan's old party, Hibernate would insert dan's
    // new active membership before switching off the old one, and the unique index would reject it.
    @Test
    void pickingTheSuggestedUserMovesThemOutOfTheLine() {
        UUID pool1 = needsPartnerOnPool1();
        join("cara");
        UUID dan = join("dan");
        UUID dansOldParty = activePartyOf(dan);
        UUID suggested = lineService.suggestPartner(pool1).suggestion().members().getFirst().userId();
        assertThat(suggested).isEqualTo(userIdOf("cara"));

        LineResponse.Table table = lineService.addPartner(pool1, userIdOf("bob"), new PartnerRequest(dan, null));

        assertThat(table.status()).isEqualTo(TableStatus.IN_PLAY);
        assertThat(labels(table.parties())).containsExactly("Sam+alice", "bob+dan");
        assertThat(partyStatus(dansOldParty)).isEqualTo("LEFT");
        assertThat(waitingLine()).containsExactly("1 cara");
        assertThat(table(lineService.getLine(poolId), "Pool 1").status()).isEqualTo(TableStatus.IN_PLAY);
    }

    @Test
    void addingTheSuggestedUserWorksToo() {
        UUID pool1 = needsPartnerOnPool1();
        UUID cara = join("cara");
        UUID suggested = lineService.suggestPartner(pool1).suggestion().members().getFirst().userId();

        LineResponse.Table table = lineService.addPartner(pool1, userIdOf("bob"), new PartnerRequest(suggested, null));

        assertThat(suggested).isEqualTo(cara);
        assertThat(labels(table.parties())).containsExactly("Sam+alice", "bob+cara");
        assertThat(lineService.getLine(poolId).waiting()).isEmpty();
    }

    @Test
    void guestPartnerFillsTheShortSide() {
        UUID pool1 = needsPartnerOnPool1();

        LineResponse.Table table = lineService.addPartner(pool1, userIdOf("bob"), new PartnerRequest(null, " Max "));

        assertThat(table.status()).isEqualTo(TableStatus.IN_PLAY);
        assertThat(labels(table.parties())).containsExactly("Sam+alice", "Max+bob");
    }

    @Test
    void userWhoIsNotFreeCannotBeThePartner() {
        UUID pool1 = needsPartnerOnPool1();
        UUID bob = userIdOf("bob");
        UUID fay = user("fay");
        lineService.join(pingPongId, fay, null);                                  // in another game's line
        UUID cara = user("cara");
        lineService.join(poolId, cara, new PartnerRequest(null, "Max"));          // in a pair

        assertConflict(() -> lineService.addPartner(pool1, bob, new PartnerRequest(fay, null)));
        assertConflict(() -> lineService.addPartner(pool1, bob, new PartnerRequest(cara, null)));
        assertThat(table(lineService.getLine(poolId), "Pool 1").status()).isEqualTo(TableStatus.NEEDS_PARTNER);
    }

    @Test
    void onlyTheShortSideCanAddAPartner() {
        UUID pool1 = needsPartnerOnPool1();
        UUID eve = join("eve"); // waiting, not at the table

        assertForbidden(() -> lineService.addPartner(pool1, userIdOf("alice"), new PartnerRequest(null, "Max"))); // the pair
        assertForbidden(() -> lineService.addPartner(pool1, eve, new PartnerRequest(null, "Max")));
        assertThat(table(lineService.getLine(poolId), "Pool 1").status()).isEqualTo(TableStatus.NEEDS_PARTNER);
    }

    @Test
    void tableThatDoesNotNeedAPartnerIsRejected() {
        UUID pool1 = tableId("Pool 1");
        UUID alice = join("alice"); // alone: WAITING_FOR_OPPONENT
        assertConflict(() -> lineService.addPartner(pool1, alice, new PartnerRequest(null, "Max")));

        join("bob");                // IN_PLAY
        assertConflict(() -> lineService.addPartner(pool1, alice, new PartnerRequest(null, "Max")));
    }

    @Test
    void whenTheShortSideLeavesTheTablePullsInTheNextParty() {
        needsPartnerOnPool1();
        lineService.join(poolId, user("cara"), new PartnerRequest(null, "Max"));
        assertThat(waitingLine()).containsExactly("1 Max+cara");

        lineService.leave(poolId, userIdOf("bob"));

        LineResponse line = lineService.getLine(poolId);
        assertThat(table(line, "Pool 1").status()).isEqualTo(TableStatus.IN_PLAY);
        assertThat(labels(table(line, "Pool 1").parties())).containsExactly("Sam+alice", "Max+cara");
        assertThat(line.waiting()).isEmpty();
    }

    @Test
    void thePairCanLeaveANeedsPartnerTableToo() {
        needsPartnerOnPool1();
        join("cara");

        lineService.leave(poolId, userIdOf("alice")); // alice and her guest Sam leave together

        LineResponse.Table pool1 = table(lineService.getLine(poolId), "Pool 1");
        assertThat(pool1.status()).isEqualTo(TableStatus.IN_PLAY);
        assertThat(labels(pool1.parties())).containsExactly("bob", "cara");
    }

    // Pool 2 off, so everyone plays on Pool 1: alice+Sam (a pair) vs bob (a solo, the short side).
    // Returns Pool 1's id.
    private UUID needsPartnerOnPool1() {
        lineService.setTableActive(tableId("Pool 2"), false);
        lineService.join(poolId, user("alice"), new PartnerRequest(null, "Sam"));
        join("bob");
        UUID pool1 = tableId("Pool 1");
        assertThat(table(lineService.getLine(poolId), "Pool 1").status()).isEqualTo(TableStatus.NEEDS_PARTNER);
        return pool1;
    }

    private UUID user(String username) {
        User user = new User(username + "@login.cuny.edu");
        user.setUsername(username);
        return userRepository.save(user).getId();
    }

    private UUID userWithoutUsername(String emailName) {
        return userRepository.save(new User(emailName + "@login.cuny.edu")).getId();
    }

    private UUID join(String username) {
        UUID userId = user(username);
        lineService.join(poolId, userId, null);
        return userId;
    }

    private List<String> waitingLine() {
        return lineService.getLine(poolId).waiting().stream()
                .map(party -> party.position() + " " + label(party))
                .toList();
    }

    private static LineResponse.Table table(LineResponse line, String name) {
        return line.tables().stream().filter(table -> table.name().equals(name)).findFirst().orElseThrow();
    }

    private static List<String> labels(List<LineResponse.Party> parties) {
        return parties.stream().map(LineServiceTest::label).toList();
    }

    // "alice", or "Sam+alice" for a pair (member names sorted, since members have no order)
    private static String label(LineResponse.Party party) {
        return party.members().stream()
                .map(member -> member.username() != null ? member.username() : member.guestName())
                .sorted()
                .collect(Collectors.joining("+"));
    }

    private UUID tableId(String name) {
        return jdbc.queryForObject("SELECT id FROM game_tables WHERE name = ?", UUID.class, name);
    }

    private UUID userIdOf(String username) {
        return jdbc.queryForObject("SELECT id FROM users WHERE username = ?", UUID.class, username);
    }

    private UUID activePartyOf(UUID userId) {
        return jdbc.queryForObject(
                "SELECT party_id FROM queue_party_members WHERE user_id = ? AND active", UUID.class, userId);
    }

    private String partyStatus(UUID partyId) {
        return jdbc.queryForObject("SELECT status FROM queue_parties WHERE id = ?", String.class, partyId);
    }

    private int partyCount() {
        return jdbc.queryForObject("SELECT count(*) FROM queue_parties", Integer.class);
    }

    private Map<String, Integer> statusCounts() {
        Map<String, Integer> counts = new HashMap<>();
        jdbc.query("SELECT status, count(*) FROM queue_parties GROUP BY status",
                rs -> {
                    counts.put(rs.getString(1), rs.getInt(2));
                });
        return counts;
    }
}

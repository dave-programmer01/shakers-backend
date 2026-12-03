package dev.dave.shakers.push;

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
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.context.annotation.Primary;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.http.client.MockClientHttpRequest;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestClient;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Predicate;

import static dev.dave.shakers.TestSupport.assertConflict;
import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.content;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.jsonPath;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.method;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withStatus;

// T19. Pushes go out asynchronously after the commit, so tests wait for them. Each test gives its phones tokens
// nobody else uses, and only looks at pushes to those, so a push still in flight from another test can't leak in.
@SpringBootTest(properties = {
        "app.auth.jwt-secret=c2hha2Vycy10ZXN0LWp3dC1zaWduaW5nLWtleS0zMmIh",
        "app.scheduling.enabled=false"})
@Import({TestClockConfig.class, PushNotificationsTest.RecordingSenderConfig.class})
@Testcontainers
class PushNotificationsTest {

    @TestConfiguration
    static class RecordingSenderConfig {
        @Bean
        @Primary
        RecordingPushSender recordingPushSender() {
            return new RecordingPushSender();
        }
    }

    // How long to keep watching for pushes that shouldn't come
    private static final Duration QUIET = Duration.ofSeconds(1);

    @Container
    @ServiceConnection
    static PostgreSQLContainer postgres = new PostgreSQLContainer("postgres:16");

    @Autowired
    private RecordingPushSender sender;

    @Autowired
    private PushTokenRepository pushTokens;

    @Autowired
    private TestClock clock;

    @Autowired
    private LineService lineService;

    @Autowired
    private MatchService matchService;

    @Autowired
    private UserRepository userRepository;

    @Autowired
    private JsonMapper jsonMapper;

    @Autowired
    private JdbcTemplate jdbc;

    private UUID poolId;
    private UUID pool1;
    private final List<String> myPhones = new ArrayList<>();

    @BeforeEach
    void clear() {
        clock.set(TestClockConfig.START);
        myPhones.clear();
        jdbc.update("DELETE FROM push_tokens");
        jdbc.update("DELETE FROM ratings");
        jdbc.update("DELETE FROM match_participants");
        jdbc.update("DELETE FROM matches");
        jdbc.update("DELETE FROM queue_party_members");
        jdbc.update("DELETE FROM queue_parties");
        jdbc.update("DELETE FROM users");
        jdbc.update("UPDATE game_tables SET active = true");
        poolId = jdbc.queryForObject("SELECT id FROM games WHERE slug = 'pool'", UUID.class);
        pool1 = tableId("Pool 1");
        lineService.setTableActive(tableId("Pool 2"), false); // Pool 1 only, so a third party waits
    }

    @Test
    void partyPulledRightAwayGetsYouAreUpOnEveryPhoneAndNobodyElseDoes() {
        UUID alice = user("alice");
        String alicesPhone = phone(alice);
        String alicesTablet = phone(alice);
        UUID bob = user("bob");
        String bobsPhone = phone(bob);
        phone(user("dan")); // not in line

        lineService.join(poolId, alice, new PartnerRequest(bob, null)); // pulled onto Pool 1 at once

        awaitPushes(3);
        assertThat(myPushes()).allSatisfy(push -> {
            assertThat(push.title()).isEqualTo("You're up");
            assertThat(push.data()).isEqualTo(Map.of("type", "YOU_ARE_UP", "tableId", pool1));
        });
        assertThat(recipientsAfterQuiet()).containsExactlyInAnyOrder(alicesPhone, alicesTablet, bobsPhone);
    }

    @Test
    void failedJoinSendsNoPush() {
        UUID alice = user("alice");
        phone(alice);
        lineService.join(poolId, alice, null);
        awaitPushes(1);

        assertConflict(() -> lineService.join(poolId, alice, null)); // already in line

        assertThat(recipientsAfterQuiet()).hasSize(1); // still just the first join's push
    }

    @Test
    void winnerReportingPushesConfirmMatchToTheLosersOnly() {
        UUID alice = user("alice");
        UUID eve = user("eve");
        phone(alice);
        phone(eve);
        lineService.join(poolId, alice, new PartnerRequest(eve, null));
        UUID bob = user("bob");
        UUID dan = user("dan");
        String bobsPhone = phone(bob);
        String dansPhone = phone(dan);
        lineService.join(poolId, bob, new PartnerRequest(dan, null));

        UUID matchId = matchService.reportResult(pool1, alice,
                new ReportResultRequest(partyOf(alice), partyOf(bob))).matchId();

        await().atMost(Duration.ofSeconds(5)).until(() -> ofType("CONFIRM_MATCH").size() == 2);
        assertThat(ofType("CONFIRM_MATCH")).allSatisfy(push ->
                assertThat(push.data()).isEqualTo(Map.of("type", "CONFIRM_MATCH", "matchId", matchId)));
        assertThat(recipientsAfterQuiet(ofTypeFilter("CONFIRM_MATCH"))).containsExactlyInAnyOrder(bobsPhone, dansPhone);
    }

    @Test
    void loserReportingSendsNoConfirmMatchPush() {
        UUID alice = user("alice");
        UUID bob = user("bob");
        phone(alice);
        phone(bob);
        lineService.join(poolId, alice, null);
        lineService.join(poolId, bob, null);

        matchService.reportResult(pool1, bob, new ReportResultRequest(partyOf(alice), partyOf(bob))); // confirms itself

        assertThat(recipientsAfterQuiet(ofTypeFilter("CONFIRM_MATCH"))).isEmpty();
    }

    @Test
    void skippedPartyIsToldAndTheNextPartyIsCalledUp() {
        UUID alice = user("alice");
        UUID bob = user("bob");
        UUID cara = user("cara");
        phone(alice);
        String bobsPhone = phone(bob);
        String carasPhone = phone(cara);
        lineService.join(poolId, alice, null);
        lineService.join(poolId, bob, null);
        clock.advance(Duration.ofSeconds(1));
        lineService.join(poolId, cara, null); // waiting
        UUID bobsParty = partyOf(bob);
        clock.advance(Duration.ofMinutes(2));

        lineService.skip(pool1, alice, bobsParty);

        await().atMost(Duration.ofSeconds(5)).until(() -> ofType("SKIPPED").size() == 1
                && ofType("YOU_ARE_UP").stream().anyMatch(push -> push.to().equals(carasPhone)));
        PushMessage skipped = ofType("SKIPPED").getFirst();
        assertThat(skipped.to()).isEqualTo(bobsPhone);
        assertThat(skipped.data()).isEqualTo(Map.of("type", "SKIPPED", "tableId", pool1));
    }

    // Expo answers DeviceNotRegistered for one of alice's two phones: that token is deleted, the other stays
    @Test
    void tokenExpoReportsAsNotRegisteredIsDeleted() {
        UUID alice = user("alice");
        String deadPhone = phone(alice);
        String livePhone = phone(alice);
        RestClient.Builder builder = RestClient.builder();
        MockRestServiceServer expo = MockRestServiceServer.bindTo(builder).build();
        expo.expect(requestTo(ExpoPushSender.SEND_URL))
                .andExpect(method(HttpMethod.POST))
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_JSON))
                .andExpect(jsonPath("$.length()").value(2))
                .andExpect(jsonPath("$[0].title").value("Test"))
                .andExpect(jsonPath("$[0].data.type").value("YOU_ARE_UP"))
                // One ticket per message, in the order sent: an error ticket at the dead token's index
                .andRespond(request -> {
                    JsonNode sent = jsonMapper.readTree(((MockClientHttpRequest) request).getBodyAsString());
                    List<String> tickets = new ArrayList<>();
                    for (JsonNode message : sent) {
                        tickets.add(message.get("to").asString().equals(deadPhone)
                                ? "{\"status\":\"error\",\"message\":\"not registered\",\"details\":{\"error\":\"DeviceNotRegistered\"}}"
                                : "{\"status\":\"ok\",\"id\":\"" + UUID.randomUUID() + "\"}");
                    }
                    return withStatus(HttpStatus.OK).contentType(MediaType.APPLICATION_JSON)
                            .body("{\"data\":[" + String.join(",", tickets) + "]}")
                            .createResponse(request);
                });
        PushDelivery delivery = new PushDelivery(pushTokens, new ExpoPushSender(builder));

        delivery.toUsers(List.of(alice), "Test", "Body", Map.of("type", "YOU_ARE_UP"));

        expo.verify();
        assertThat(pushTokens.findTokensByUserIds(List.of(alice))).containsExactly(livePhone);
    }

    // Someone logged out and a friend logged in on the same phone
    @Test
    void sameTokenRegisteredByAnotherUserMovesToThem() {
        UUID alice = user("alice");
        UUID bob = user("bob");
        String sharedPhone = phone(alice);
        clock.advance(Duration.ofHours(2));

        pushTokens.register(bob, sharedPhone, clock.instant());

        assertThat(jdbc.queryForObject("SELECT count(*) FROM push_tokens WHERE token = ?", Integer.class, sharedPhone))
                .isEqualTo(1);
        assertThat(pushTokens.findTokensByUserIds(List.of(alice))).isEmpty();
        assertThat(pushTokens.findTokensByUserIds(List.of(bob))).containsExactly(sharedPhone);
        assertThat(jdbc.queryForObject("SELECT last_seen_at > created_at FROM push_tokens WHERE token = ?",
                Boolean.class, sharedPhone)).isTrue();
        // Logging out on alice's account no longer touches it; bob's logout removes it
        pushTokens.deleteByTokenAndUserId(sharedPhone, alice);
        assertThat(pushTokens.findTokensByUserIds(List.of(bob))).containsExactly(sharedPhone);
        pushTokens.deleteByTokenAndUserId(sharedPhone, bob);
        assertThat(pushTokens.findTokensByUserIds(List.of(bob))).isEmpty();
    }

    private UUID user(String username) {
        User user = new User(username + "@login.cuny.edu");
        user.setUsername(username);
        return userRepository.save(user).getId();
    }

    // Registers a new phone for the user, with a token no other test uses
    private String phone(UUID userId) {
        String token = "ExponentPushToken[" + UUID.randomUUID() + "]";
        pushTokens.register(userId, token, clock.instant());
        myPhones.add(token);
        return token;
    }

    private List<PushMessage> myPushes() {
        return sender.sent().stream().filter(push -> myPhones.contains(push.to())).toList();
    }

    private List<PushMessage> ofType(String type) {
        return myPushes().stream().filter(ofTypeFilter(type)).toList();
    }

    private static Predicate<PushMessage> ofTypeFilter(String type) {
        return push -> type.equals(push.data().get("type"));
    }

    private void awaitPushes(int count) {
        await().atMost(Duration.ofSeconds(5)).until(() -> myPushes().size() >= count);
    }

    // Waits a moment for anything else that might still arrive, then returns who got pushes
    private List<String> recipientsAfterQuiet() {
        return recipientsAfterQuiet(push -> true);
    }

    private List<String> recipientsAfterQuiet(Predicate<PushMessage> filter) {
        await().pollDelay(QUIET).atMost(QUIET.plusSeconds(1)).until(() -> true);
        return myPushes().stream().filter(filter).map(PushMessage::to).toList();
    }

    private UUID tableId(String name) {
        return jdbc.queryForObject("SELECT id FROM game_tables WHERE name = ?", UUID.class, name);
    }

    private UUID partyOf(UUID userId) {
        return jdbc.queryForObject(
                "SELECT party_id FROM queue_party_members WHERE user_id = ? AND active", UUID.class, userId);
    }
}

package dev.dave.shakers.line;

import dev.dave.shakers.auth.TokenService;
import dev.dave.shakers.matches.MatchService;
import dev.dave.shakers.matches.ReportResultRequest;
import dev.dave.shakers.users.User;
import dev.dave.shakers.users.UserRepository;
import org.assertj.core.api.ThrowableAssert.ThrowingCallable;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.messaging.converter.JacksonJsonMessageConverter;
import org.springframework.messaging.simp.stomp.StompFrameHandler;
import org.springframework.messaging.simp.stomp.StompHeaders;
import org.springframework.messaging.simp.stomp.StompSession;
import org.springframework.messaging.simp.stomp.StompSessionHandlerAdapter;
import org.springframework.web.client.RestClient;
import org.springframework.web.socket.TextMessage;
import org.springframework.web.socket.WebSocketHttpHeaders;
import org.springframework.web.socket.WebSocketSession;
import org.springframework.web.socket.client.standard.StandardWebSocketClient;
import org.springframework.web.socket.handler.TextWebSocketHandler;
import org.springframework.web.socket.messaging.WebSocketStompClient;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;
import tools.jackson.databind.json.JsonMapper;

import java.lang.reflect.Type;
import java.net.URI;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Predicate;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.awaitility.Awaitility.await;

// T18, against a real server on a random port with a real STOMP client.
// Heartbeats every second here (10 in production), so the heartbeat tests take seconds, not half a minute.
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = {
        "app.auth.jwt-secret=c2hha2Vycy10ZXN0LWp3dC1zaWduaW5nLWtleS0zMmIh",
        "app.scheduling.enabled=false",
        "app.websocket.heartbeat=1s"})
@Testcontainers
class LineUpdatesTest {

    @Container
    @ServiceConnection
    static PostgreSQLContainer postgres = new PostgreSQLContainer("postgres:16");

    @LocalServerPort
    private int port;

    @Autowired
    private TokenService tokenService;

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

    private WebSocketStompClient stompClient;
    private final List<StompSession> sessions = new ArrayList<>();
    private final List<WebSocketSession> rawSessions = new ArrayList<>();
    private UUID poolId;

    @BeforeEach
    void setUp() {
        jdbc.update("DELETE FROM push_tokens");
        jdbc.update("DELETE FROM ratings");
        jdbc.update("DELETE FROM match_participants");
        jdbc.update("DELETE FROM matches");
        jdbc.update("DELETE FROM queue_party_members");
        jdbc.update("DELETE FROM queue_parties");
        jdbc.update("DELETE FROM users");
        jdbc.update("DELETE FROM game_tables WHERE name NOT IN ('Pool 1', 'Pool 2', 'Ping Pong 1')");
        jdbc.update("UPDATE game_tables SET active = true");
        poolId = jdbc.queryForObject("SELECT id FROM games WHERE slug = 'pool'", UUID.class);
        stompClient = new WebSocketStompClient(new StandardWebSocketClient());
        stompClient.setMessageConverter(new JacksonJsonMessageConverter(jsonMapper));
    }

    @AfterEach
    void disconnect() throws Exception {
        sessions.stream().filter(StompSession::isConnected).forEach(StompSession::disconnect);
        sessions.clear();
        for (WebSocketSession session : rawSessions) {
            if (session.isOpen()) {
                session.close();
            }
        }
        rawSessions.clear();
    }

    @Test
    void joinSendsASnapshotWithTheNewPartyWithin2Seconds() throws Exception {
        BlockingQueue<LineResponse> snapshots = subscribe(connect(user("watcher")), poolId);
        User alice = user("alice");

        Instant joined = Instant.now();
        assertThat(post("/games/" + poolId + "/line", alice)).isEqualTo(201);

        LineResponse snapshot = awaitSnapshot(snapshots, line -> hasMember(line, "alice"), Duration.ofSeconds(2));
        assertThat(Duration.between(joined, Instant.now())).isLessThan(Duration.ofSeconds(2));
        assertThat(snapshot.tables().getFirst().name()).isEqualTo("Pool 1");
        assertThat(snapshot.tables().getFirst().parties()).hasSize(1);
        assertThat(snapshot.lineVersion()).isEqualTo(lineVersion());
    }

    @Test
    void connectWithoutATokenOrWithABadOneIsRejected() throws Exception {
        String valid = tokenService.issue(user("alice"));
        String tampered = valid.substring(0, valid.length() - 10) + "AAAAAAAAAA";

        assertRejected(() -> connect((String) null));
        assertRejected(() -> connect("not-a-jwt"));
        assertRejected(() -> connect(tampered));
        assertThat(connect(valid).isConnected()).isTrue();
    }

    // The 409 happens after the change started (lineVersion was bumped, a LineChangedEvent published) and rolls
    // it all back. Only an after-commit listener stays quiet; a plain @EventListener would already have sent.
    // alice gets in line before anyone watches, so the only thing this test sees is the failed join.
    @Test
    void joinThatFailsSendsNothing() throws Exception {
        User alice = user("alice");
        lineService.join(poolId, alice.getId(), null);
        BlockingQueue<LineResponse> snapshots = subscribe(connect(user("watcher")), poolId);
        long versionBefore = lineVersion();

        assertThat(post("/games/" + poolId + "/line", alice)).isEqualTo(409); // already in line

        assertThat(snapshots.poll(1, TimeUnit.SECONDS)).isNull();
        assertThat(lineVersion()).isEqualTo(versionBefore);
    }

    @Test
    void lineVersionGoesUpOncePerSuccessfulChangeAndNeverForAFailedOne() {
        User alice = user("alice");
        User bob = user("bob");
        UUID pool1 = tableId("Pool 1");
        long start = lineVersion();

        PartyResponse joined = lineService.join(poolId, alice.getId(), null);
        assertThat(lineVersion()).isEqualTo(start + 1);
        assertThat(joined.lineVersion()).isEqualTo(start + 1); // the HTTP response carries it too

        assertFails(() -> lineService.join(poolId, alice.getId(), null));     // already in line
        assertThat(lineVersion()).isEqualTo(start + 1);

        lineService.join(poolId, bob.getId(), null);                           // a join that also fills a table
        assertThat(lineVersion()).isEqualTo(start + 2);

        LineResponse.Table checkedIn = lineService.checkIn(pool1, alice.getId());
        assertThat(lineVersion()).isEqualTo(start + 3);
        assertThat(checkedIn.lineVersion()).isEqualTo(start + 3);

        assertFails(() -> lineService.leave(poolId, bob.getId()));             // IN_PLAY: report a result instead
        assertThat(lineVersion()).isEqualTo(start + 3);

        UUID aliceParty = partyOf(alice.getId());
        UUID bobParty = partyOf(bob.getId());
        matchService.reportResult(pool1, bob.getId(), new ReportResultRequest(aliceParty, bobParty));
        assertThat(lineVersion()).isEqualTo(start + 4);

        assertFails(() -> lineService.addTable(poolId, "Pool 1"));             // duplicate name
        assertThat(lineVersion()).isEqualTo(start + 4);

        assertThat(lineService.getLine(poolId).lineVersion()).isEqualTo(start + 4);
    }

    @Test
    void serverSendsHeartbeatsToAClientThatAsksForThem() throws Exception {
        RawStompClient client = rawConnect("0,1000"); // sends none, wants one from the server every second

        // Offers to send every 500ms so its checks run twice per interval; agrees on 1s with this client
        assertThat(client.connectedFrame()).contains("heart-beat:500,1000");
        await().atMost(Duration.ofSeconds(5)).until(() -> client.heartbeats().get() >= 2);
    }

    // A phone whose network dropped: it promised a heartbeat every second, then goes quiet.
    // The broker closes it after 3 missed intervals.
    @Test
    void clientThatGoesSilentIsDisconnected() throws Exception {
        RawStompClient client = rawConnect("1000,0");

        await().atMost(Duration.ofSeconds(8)).until(() -> !client.session().isOpen());
    }

    // A plain WebSocket that sends the STOMP CONNECT frame by hand, so the test picks the heart-beat header and
    // sees heartbeat frames ("\n") that a STOMP client library would swallow
    private RawStompClient rawConnect(String heartBeat) throws Exception {
        BlockingQueue<String> frames = new LinkedBlockingQueue<>();
        AtomicInteger heartbeats = new AtomicInteger();
        WebSocketSession session = new StandardWebSocketClient().execute(new TextWebSocketHandler() {
            @Override
            protected void handleTextMessage(WebSocketSession session, TextMessage message) {
                if (message.getPayload().equals("\n")) {
                    heartbeats.incrementAndGet();
                } else {
                    frames.add(message.getPayload());
                }
            }
        }, new WebSocketHttpHeaders(), URI.create("ws://localhost:" + port + "/ws")).get(5, TimeUnit.SECONDS);
        rawSessions.add(session);
        session.sendMessage(new TextMessage("CONNECT\naccept-version:1.2\nhost:localhost\nheart-beat:" + heartBeat
                + "\nAuthorization:Bearer " + tokenService.issue(user("raw" + rawSessions.size())) + "\n\n\u0000"));
        String connected = frames.poll(5, TimeUnit.SECONDS);
        assertThat(connected).startsWith("CONNECTED");
        return new RawStompClient(session, connected, heartbeats);
    }

    private record RawStompClient(WebSocketSession session, String connectedFrame, AtomicInteger heartbeats) {
    }

    // Subscribes, and returns the queue that snapshots arrive in. SUBSCRIBE gets no acknowledgement from the
    // simple broker (no RECEIPT), so this makes harmless line changes until a snapshot arrives, which means the
    // subscription is live, then waits for quiet so no warm-up snapshot leaks into the test.
    private BlockingQueue<LineResponse> subscribe(StompSession session, UUID gameId) throws InterruptedException {
        BlockingQueue<LineResponse> snapshots = new LinkedBlockingQueue<>();
        session.subscribe(LineBroadcaster.topic(gameId), new StompFrameHandler() {
            @Override
            public Type getPayloadType(StompHeaders headers) {
                return LineResponse.class;
            }

            @Override
            public void handleFrame(StompHeaders headers, Object payload) {
                snapshots.add((LineResponse) payload);
            }
        });
        UUID warmUpTable = tableId("Pool 2");
        boolean live = false;
        for (int i = 0; i < 50 && !live; i++) {
            lineService.setTableActive(warmUpTable, true); // already active: no real change, but a new snapshot
            live = snapshots.poll(100, TimeUnit.MILLISECONDS) != null;
        }
        assertThat(live).as("the subscription never received anything").isTrue();
        while (snapshots.poll(300, TimeUnit.MILLISECONDS) != null) {
            // drain until quiet
        }
        return snapshots;
    }

    private static LineResponse awaitSnapshot(BlockingQueue<LineResponse> snapshots, Predicate<LineResponse> wanted,
                                              Duration within) throws InterruptedException {
        long deadline = System.nanoTime() + within.toNanos();
        while (System.nanoTime() < deadline) {
            LineResponse snapshot = snapshots.poll(deadline - System.nanoTime(), TimeUnit.NANOSECONDS);
            if (snapshot != null && wanted.test(snapshot)) {
                return snapshot;
            }
        }
        throw new AssertionError("No matching snapshot within " + within);
    }

    private static boolean hasMember(LineResponse line, String username) {
        return Stream.concat(line.tables().stream().flatMap(table -> table.parties().stream()), line.waiting().stream())
                .flatMap(party -> party.members().stream())
                .anyMatch(member -> username.equals(member.username()));
    }

    private StompSession connect(User user) throws Exception {
        return connect(tokenService.issue(user));
    }

    private StompSession connect(String bearerToken) throws Exception {
        StompHeaders connectHeaders = new StompHeaders();
        if (bearerToken != null) {
            connectHeaders.add("Authorization", "Bearer " + bearerToken);
        }
        StompSession session = stompClient.connectAsync("ws://localhost:" + port + "/ws", new WebSocketHttpHeaders(),
                connectHeaders, new StompSessionHandlerAdapter() {
                }).get(5, TimeUnit.SECONDS);
        sessions.add(session);
        return session;
    }

    private static void assertRejected(ThrowingCallable connect) {
        assertThatThrownBy(connect).isInstanceOf(java.util.concurrent.ExecutionException.class);
    }

    private static void assertFails(ThrowingCallable call) {
        assertThatThrownBy(call).isInstanceOf(RuntimeException.class);
    }

    private int post(String path, User user) {
        return RestClient.create("http://localhost:" + port).post().uri(path)
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + tokenService.issue(user))
                .contentType(MediaType.APPLICATION_JSON)
                .body("{}")
                .exchange((request, response) -> response.getStatusCode().value());
    }

    private User user(String username) {
        User user = new User(username + "@login.cuny.edu");
        user.setUsername(username);
        return userRepository.save(user);
    }

    private long lineVersion() {
        return jdbc.queryForObject("SELECT line_version FROM games WHERE id = ?", Long.class, poolId);
    }

    private UUID tableId(String name) {
        return jdbc.queryForObject("SELECT id FROM game_tables WHERE name = ?", UUID.class, name);
    }

    private UUID partyOf(UUID userId) {
        return jdbc.queryForObject(
                "SELECT party_id FROM queue_party_members WHERE user_id = ? AND active", UUID.class, userId);
    }
}

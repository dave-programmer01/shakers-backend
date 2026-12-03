package dev.dave.shakers.line;

import com.fasterxml.jackson.annotation.JsonInclude;
import dev.dave.shakers.games.Game;
import dev.dave.shakers.games.GameTable;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Collectors;
import java.util.stream.IntStream;

// lineVersion: the app ignores any line or table view with a lower lineVersion than one it already has. That
// keeps it right when its own HTTP response and a WebSocket snapshot arrive in the wrong order.
public record LineResponse(long lineVersion, List<Table> tables, List<Party> waiting) {

    // Table views are also returned on their own (check-in, skip, partner, result), so each carries the version too
    public record Table(UUID id, String name, TableStatus status, List<Party> parties, long lineVersion) {

        // playing: the PLAYING parties at this table, in line order
        public static Table of(GameTable table, List<QueueParty> playing) {
            return new Table(table.getId(), table.getName(), TableStatus.of(playing),
                    playing.stream().map(party -> Party.of(party, null)).toList(),
                    table.getGame().getLineVersion());
        }
    }

    // position is only set for waiting parties; pulledAt and checkedInAt only for seated ones. The app shows
    // "Skip" on the other party once it's 2 minutes past their pulledAt and they have no checkedInAt.
    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record Party(UUID partyId, Integer position, List<MemberResponse> members, Instant joinedAt,
                        Instant pulledAt, Instant checkedInAt) {

        static Party of(QueueParty party, Integer position) {
            return new Party(party.getId(), position,
                    party.getMembers().stream().map(MemberResponse::from).toList(), party.getJoinedAt(),
                    party.getPulledAt(), party.getCheckedInAt());
        }
    }

    // activeParties: WAITING and PLAYING parties, already in line order (joinedAt, then id)
    static LineResponse of(Game game, List<GameTable> activeTables, List<QueueParty> activeParties) {
        Map<UUID, List<QueueParty>> seated = activeParties.stream()
                .filter(party -> party.getStatus() == PartyStatus.PLAYING)
                .collect(Collectors.groupingBy(party -> party.getTable().getId()));

        List<Table> tables = activeTables.stream()
                .map(table -> Table.of(table, seated.getOrDefault(table.getId(), List.of())))
                .toList();

        List<QueueParty> waiting = activeParties.stream()
                .filter(party -> party.getStatus() == PartyStatus.WAITING)
                .toList();
        List<Party> positions = IntStream.range(0, waiting.size())
                .mapToObj(i -> Party.of(waiting.get(i), i + 1))
                .toList();

        return new LineResponse(game.getLineVersion(), tables, positions);
    }
}

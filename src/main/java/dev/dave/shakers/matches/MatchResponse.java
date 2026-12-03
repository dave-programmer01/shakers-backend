package dev.dave.shakers.matches;

import com.fasterxml.jackson.annotation.JsonInclude;
import dev.dave.shakers.users.User;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

public record MatchResponse(
        UUID id,
        UUID gameId,
        UUID tableId,
        MatchFormat format,
        MatchStatus status,
        boolean rated,
        UUID reportedBy,
        Instant reportedAt,
        UUID resolvedBy,
        Instant resolvedAt,
        List<Participant> participants
) {

    // A user has userId + username; a guest has only guestName
    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record Participant(UUID userId, String username, String guestName, Side side, MatchResult result) {

        static Participant from(MatchParticipant participant) {
            User user = participant.getUser();
            return new Participant(
                    user == null ? null : user.getId(),
                    user == null ? null : user.getUsername(),
                    participant.getGuestName(),
                    participant.getSide(),
                    participant.getResult());
        }
    }

    public static MatchResponse from(Match match) {
        return new MatchResponse(
                match.getId(),
                match.getGame().getId(),
                match.getTable() == null ? null : match.getTable().getId(),
                match.getFormat(),
                match.getStatus(),
                match.isRated(),
                match.getReportedBy(),
                match.getReportedAt(),
                match.getResolvedBy(),
                match.getResolvedAt(),
                match.getParticipants().stream().map(Participant::from).toList());
    }
}

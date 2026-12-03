package dev.dave.shakers.line;

import com.fasterxml.jackson.annotation.JsonInclude;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

// Returned from joining: tableId is set if fillTables seated the party straight away. lineVersion is the version
// this join produced, so the app can ignore any older snapshot that arrives after it.
@JsonInclude(JsonInclude.Include.NON_NULL)
public record PartyResponse(UUID partyId, PartyStatus status, UUID tableId, List<MemberResponse> members,
                            Instant joinedAt, long lineVersion) {

    public static PartyResponse from(QueueParty party) {
        return new PartyResponse(
                party.getId(),
                party.getStatus(),
                party.getTable() == null ? null : party.getTable().getId(),
                party.getMembers().stream().map(MemberResponse::from).toList(),
                party.getJoinedAt(),
                party.getGame().getLineVersion());
    }
}

package dev.dave.shakers.matches;

import dev.dave.shakers.line.LineResponse;

import java.util.UUID;

// table is the table after the result: the winners, plus whoever came up from the line
public record ReportResultResponse(UUID matchId, MatchStatus matchStatus, LineResponse.Table table) {
}

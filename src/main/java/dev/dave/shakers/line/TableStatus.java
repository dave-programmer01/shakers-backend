package dev.dave.shakers.line;

import java.util.List;

public enum TableStatus {
    OPEN,                 // 0 parties
    WAITING_FOR_OPPONENT, // 1 party
    IN_PLAY,              // 2 parties of the same size
    NEEDS_PARTNER;        // 2 parties of different sizes: the 1-member party is short a partner

    // The one place table status is worked out. playing: the PLAYING parties at one table.
    public static TableStatus of(List<QueueParty> playing) {
        return switch (playing.size()) {
            case 0 -> OPEN;
            case 1 -> WAITING_FOR_OPPONENT;
            default -> playing.get(0).getMembers().size() == playing.get(1).getMembers().size()
                    ? IN_PLAY
                    : NEEDS_PARTNER;
        };
    }
}

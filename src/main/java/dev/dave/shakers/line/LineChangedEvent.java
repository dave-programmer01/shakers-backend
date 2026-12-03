package dev.dave.shakers.line;

import java.util.UUID;

// Published by LineService.lockForLineChange; LineBroadcaster sends a snapshot once the change has committed
public record LineChangedEvent(UUID gameId) {
}

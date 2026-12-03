package dev.dave.shakers.line;

public enum PartyStatus {
    WAITING,  // in line
    PLAYING,  // at a table
    DONE,     // lost a match
    LEFT,     // left the line
    NO_SHOW,  // skipped: called up, but never checked in
    CLOSED;   // still in line when the nightly reset ran

    public boolean isActive() {
        return this == WAITING || this == PLAYING;
    }
}

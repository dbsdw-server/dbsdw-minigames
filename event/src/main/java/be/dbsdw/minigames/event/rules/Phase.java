package be.dbsdw.minigames.event.rules;

/** Where the event is: before the signup, queue open, waiting for enough players, a round playing, or between rounds. */
public enum Phase {
    BEFORE, SIGNUP, WAITING, PLAYING, BREAK, ENDED
}

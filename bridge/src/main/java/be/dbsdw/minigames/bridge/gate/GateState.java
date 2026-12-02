package be.dbsdw.minigames.bridge.gate;

/**
 * Where survival stands in the opening event: CLOSED (before the event; only staff get in), EVENT (everyone who
 * logs in is sent to the minigame server and waits at spawn until then) and OPEN (nothing is held).
 */
public enum GateState {
    CLOSED, EVENT, OPEN
}

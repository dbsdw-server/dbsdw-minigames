package be.dbsdw.minigames.tips;

import java.util.List;

/**
 * One survival tip.
 *
 * @param id       the key of its texts ({@code tip.<id>.short|hover|text}) and of its state
 * @param kind     a moment tip waits for its moment; a ladder tip comes by itself, in catalog order
 * @param icon     the vanilla material shown in {@code /tips} and in its dialog
 * @param commands typing one of these (first words, any namespace) marks the tip done, even before it was shown
 * @param needs    the command the player must be allowed to run for the tip to make sense, or null
 */
public record Tip(String id, Kind kind, String icon, List<String> commands, String needs) {
    public enum Kind { MOMENT, LADDER }

    public Tip {
        commands = List.copyOf(commands);
    }
}

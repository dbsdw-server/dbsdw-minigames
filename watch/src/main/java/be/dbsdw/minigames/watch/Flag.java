package be.dbsdw.minigames.watch;

/**
 * One Vulcan flag with the plugin's context.
 *
 * @param time     epoch millis
 * @param check    check name and type, e.g. {@code Jump A}
 * @param category Vulcan's category, e.g. {@code movement}, {@code combat}
 * @param vl       violation level of that check after this flag
 * @param maxVl    the VL at which Vulcan punishes
 * @param experimental whether Vulcan marks the check experimental
 * @param info     Vulcan's own detail text
 */
public record Flag(
        long time,
        String check,
        String category,
        int vl,
        int maxVl,
        boolean experimental,
        String info,
        FlagContext context) {
}

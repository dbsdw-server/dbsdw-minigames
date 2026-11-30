package be.dbsdw.minigames.survivalcore;

import net.kyori.adventure.key.Key;
import net.kyori.adventure.sound.Sound;

/** Interface sounds: our own sound event from the survival pack, or a vanilla sound for players without it. */
public enum UiSound {
    CLICK("ui.click", "minecraft:ui.button.click", 0.6f, 1.2f),
    PAGE("ui.page", "minecraft:item.book.page_turn", 0.8f, 1.0f),
    DENY("ui.deny", "minecraft:block.note_block.bass", 0.7f, 0.6f),
    DELIVER("ui.deliver", "minecraft:entity.item.pickup", 0.8f, 0.9f),
    PROGRESS("quest.progress", "minecraft:block.note_block.chime", 0.5f, 1.6f),
    COMPLETE("quest.complete", "minecraft:ui.toast.challenge_complete", 0.7f, 1.0f),
    CLAIM("quest.claim", "minecraft:entity.player.levelup", 0.8f, 1.1f),
    UNLOCK("tier.unlock", "minecraft:block.beacon.activate", 0.8f, 1.2f);

    private final String own;
    private final String vanilla;
    private final float volume;
    private final float pitch;

    UiSound(String own, String vanilla, float volume, float pitch) {
        this.own = own;
        this.vanilla = vanilla;
        this.volume = volume;
        this.pitch = pitch;
    }

    Sound sound(boolean pack) {
        return pack
                ? Sound.sound(Key.key("dbsdw", "survival." + own), Sound.Source.MASTER, 1f, 1f)
                : Sound.sound(Key.key(vanilla), Sound.Source.MASTER, volume, pitch);
    }

    /** The sound event name in the pack's sounds.json. */
    public String packEvent() {
        return "survival." + own;
    }
}

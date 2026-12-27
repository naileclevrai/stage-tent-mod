package com.nailec.stagetents.client;

import java.util.Objects;

/**
 * One value on a settings screen that takes effect as soon as it is touched. Every packet of such a screen carries all of
 * its values, so the ones this player did not touch have to follow the block, or they would undo somebody else's change.
 */
final class LiveSetting<T> {
    /** How long a value set here wins over the block's, while the server's answer is on its way. */
    static final long HOLD_MS = 1500;

    private T value;
    private long heldUntil;
    private boolean held;

    LiveSetting(T fallback) {
        value = fallback;
    }

    T get() {
        return value;
    }

    /** The player chose this value. */
    void set(T chosen, long now) {
        value = chosen;
        heldUntil = now + HOLD_MS;
        held = true;
    }

    /** Takes the block's value unless the player has just chosen one. Null: the block is not there. True if it changed. */
    boolean follow(T world, long now) {
        if (held && now - heldUntil < 0) return false;
        held = false;
        if (world == null || Objects.equals(world, value)) return false;
        value = world;
        return true;
    }
}

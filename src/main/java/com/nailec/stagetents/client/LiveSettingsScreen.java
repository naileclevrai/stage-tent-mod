package com.nailec.stagetents.client;

import net.minecraft.Util;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Function;

/** Settings of one block, sent as they are touched. What this player leaves alone follows the block while the screen is open. */
abstract class LiveSettingsScreen extends Screen {
    protected final BlockPos pos;
    private final List<Followed<?>> settings = new ArrayList<>();
    /** The block changed since the buttons and sliders were made. */
    private boolean stale;

    private record Followed<T>(LiveSetting<T> setting, Function<LiveSettingsScreen, T> world) {
        boolean follow(LiveSettingsScreen screen, long now) {
            return setting.follow(world.apply(screen), now);
        }
    }

    protected LiveSettingsScreen(BlockPos pos, Component title) {
        super(title);
        this.pos = pos;
    }

    /** Sends every value to the server. */
    protected abstract void send();

    /** A value read from the block entity, or {@code fallback} until there is one. */
    protected final <T, B extends BlockEntity> LiveSetting<T> fromEntity(T fallback, Class<B> type, Function<B, T> read) {
        return add(fallback, s -> {
            BlockEntity be = s.minecraft == null || s.minecraft.level == null ? null : s.minecraft.level.getBlockEntity(s.pos);
            return type.isInstance(be) ? read.apply(type.cast(be)) : null;
        });
    }

    /** A value read from the block state. {@code read} gives null if it is another block. */
    protected final <T> LiveSetting<T> fromState(T fallback, Function<BlockState, T> read) {
        return add(fallback, s -> s.minecraft == null || s.minecraft.level == null ? null : read.apply(s.minecraft.level.getBlockState(s.pos)));
    }

    private <T> LiveSetting<T> add(T fallback, Function<LiveSettingsScreen, T> world) {
        LiveSetting<T> setting = new LiveSetting<>(fallback);
        settings.add(new Followed<>(setting, world));
        return setting;
    }

    /** The player touched one value: the others are brought up to date before everything is sent. */
    protected final <T> void change(LiveSetting<T> setting, T value) {
        setting.set(value, Util.getMillis());
        stale |= follow();
        send();
    }

    private boolean follow() {
        boolean changed = false;
        long now = Util.getMillis();
        for (Followed<?> f : settings) changed |= f.follow(this, now);
        return changed;
    }

    @Override
    protected void init() {
        follow();
        stale = false;
    }

    @Override
    public void tick() {
        stale |= follow();
        // Not under the player's hand: a slider being dragged would be replaced.
        if (stale && !isDragging()) rebuildWidgets();
    }

    @Override
    public boolean isPauseScreen() {
        return false;
    }
}

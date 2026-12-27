package com.nailec.stagetents.client;

import com.nailec.stagetents.furniture.MachineBlockEntity;
import com.nailec.stagetents.furniture.MachineKind;
import com.nailec.stagetents.network.ConfigureMachinePacket;
import com.nailec.stagetents.network.ModNetwork;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.AbstractSliderButton;
import net.minecraft.client.gui.components.Button;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.util.Mth;

import java.util.Locale;
import java.util.function.IntConsumer;
import java.util.function.IntFunction;

/** Controls of a machine: lift, mast tilt and load for the forklift, outriggers and extension deck for the lifts. */
public class MachineScreen extends LiveSettingsScreen {
    private static final int W = 230;

    private MachineKind kind = MachineKind.FORKLIFT;
    private final LiveSetting<Integer> lift = fromEntity(0, MachineBlockEntity.class, MachineBlockEntity::lift);
    private final LiveSetting<Integer> tilt = fromEntity(0, MachineBlockEntity.class, MachineBlockEntity::tilt);
    private final LiveSetting<Integer> load = fromEntity(0, MachineBlockEntity.class, MachineBlockEntity::load);
    private final LiveSetting<Boolean> outriggers = fromEntity(false, MachineBlockEntity.class, MachineBlockEntity::outriggers);
    private final LiveSetting<Boolean> deck = fromEntity(false, MachineBlockEntity.class, MachineBlockEntity::deck);

    public MachineScreen(BlockPos pos) {
        super(pos, Component.empty());
    }

    @Override
    protected void send() {
        ModNetwork.CHANNEL.sendToServer(new ConfigureMachinePacket(pos, lift.get(), tilt.get(), load.get(), outriggers.get(), deck.get()));
    }

    @Override
    public Component getTitle() {
        return Component.translatable("block.stagetents." + switch (kind) {
            case FORKLIFT -> "forklift";
            case SCISSOR -> "scissor_lift";
            case RT_SCISSOR -> "rt_scissor_lift";
        });
    }

    @Override
    protected void init() {
        if (minecraft != null && minecraft.level != null && minecraft.level.getBlockEntity(pos) instanceof MachineBlockEntity be) {
            kind = be.kind();
        }
        super.init();
        int x = (width - W) / 2;
        int y = height / 2 - 52;
        String liftKey = kind == MachineKind.FORKLIFT ? "screen.stagetents.machine.fork_height" : "screen.stagetents.machine.platform_height";
        addRenderableWidget(new Slider(x, y, 0, kind.liftSteps, lift.get(), v -> Component.translatable(liftKey, metres(v)), v -> change(lift, v)));
        y += 24;
        if (kind.hasTilt()) {
            addRenderableWidget(new Slider(x, y, MachineKind.TILT_MIN, MachineKind.TILT_MAX, tilt.get(),
                    v -> Component.translatable("screen.stagetents.machine.tilt", v), v -> change(tilt, v)));
            y += 24;
        }
        if (kind.hasLoad()) {
            addRenderableWidget(Button.builder(loadLabel(), b -> {
                change(load, (load.get() + 1) % MachineKind.LOADS.length);
                b.setMessage(loadLabel());
            }).bounds(x, y, W, 20).build());
            y += 24;
        }
        if (kind.hasOutriggers()) {
            addRenderableWidget(Button.builder(toggle("outriggers", outriggers.get()), b -> {
                change(outriggers, !outriggers.get());
                b.setMessage(toggle("outriggers", outriggers.get()));
            }).bounds(x, y, W, 20).build());
            y += 24;
        }
        if (kind.hasDeck()) {
            addRenderableWidget(Button.builder(toggle("deck", deck.get()), b -> {
                change(deck, !deck.get());
                b.setMessage(toggle("deck", deck.get()));
            }).bounds(x, y, W, 20).build());
            y += 24;
        }
        addRenderableWidget(Button.builder(Component.translatable("gui.done"), b -> onClose()).bounds(x, y + 4, W, 20).build());
    }

    private String metres(int step) {
        double m = kind == MachineKind.FORKLIFT ? step * kind.step : kind.scissor().deck(step * kind.step);
        return String.format(Locale.ROOT, "%.2f", m);
    }

    private Component loadLabel() {
        return Component.translatable("screen.stagetents.machine.load",
                Component.translatable("screen.stagetents.machine.load." + MachineKind.LOADS[load.get()]));
    }

    private static Component toggle(String what, boolean on) {
        return Component.translatable("screen.stagetents.machine." + what + (on ? ".on" : ".off"));
    }

    @Override
    public void render(GuiGraphics g, int mouseX, int mouseY, float partialTick) {
        renderBackground(g);
        g.drawCenteredString(font, getTitle(), width / 2, height / 2 - 72, 0xFFFFFF);
        super.render(g, mouseX, mouseY, partialTick);
    }

    private static final class Slider extends AbstractSliderButton {
        private final int min;
        private final int max;
        private final IntFunction<Component> label;
        private final IntConsumer set;
        private int last;

        Slider(int x, int y, int min, int max, int value, IntFunction<Component> label, IntConsumer set) {
            super(x, y, W, 20, Component.empty(), (Mth.clamp(value, min, max) - min) / (double) Math.max(1, max - min));
            this.min = min;
            this.max = max;
            this.label = label;
            this.set = set;
            this.last = value;
            updateMessage();
        }

        private int current() {
            return Mth.clamp(min + (int) Math.round(value * (max - min)), min, max);
        }

        @Override
        protected void updateMessage() {
            setMessage(label.apply(current()));
        }

        @Override
        protected void applyValue() {
            int v = current();
            if (v == last) return;
            last = v;
            set.accept(v);
        }
    }
}

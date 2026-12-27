package com.nailec.stagetents.client;

import com.nailec.stagetents.furniture.WaterCannonBlock;
import com.nailec.stagetents.furniture.WaterCannonBlockEntity;
import com.nailec.stagetents.network.ConfigureCannonPacket;
import com.nailec.stagetents.network.ModNetwork;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.AbstractSliderButton;
import net.minecraft.client.gui.components.Button;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.util.Mth;

/** Tilt, pan and plume length of a water cannon. */
public class CannonScreen extends LiveSettingsScreen {
    private static final int W = 220;

    private final LiveSetting<Integer> pitch = fromState(7,
            s -> s.getBlock() instanceof WaterCannonBlock ? s.getValue(WaterCannonBlock.PITCH) : null);
    private final LiveSetting<Integer> range = fromEntity(4, WaterCannonBlockEntity.class, WaterCannonBlockEntity::range);
    private final LiveSetting<Integer> yaw = fromEntity(0, WaterCannonBlockEntity.class, WaterCannonBlockEntity::yaw);

    public CannonScreen(BlockPos pos) {
        super(pos, Component.translatable("block.stagetents.water_cannon"));
    }

    @Override
    protected void send() {
        ModNetwork.CHANNEL.sendToServer(new ConfigureCannonPacket(pos, pitch.get(), range.get(), yaw.get()));
    }

    @Override
    protected void init() {
        super.init();
        int x = (width - W) / 2;
        int y = height / 2 - 48;
        addRenderableWidget(new Slider(x, y, 0, WaterCannonBlock.MAX, pitch.get(), 0, v -> change(pitch, v)));
        addRenderableWidget(new Slider(x, y + 24, 0, (WaterCannonBlockEntity.YAW_MAX - WaterCannonBlockEntity.YAW_MIN) / WaterCannonBlockEntity.YAW_STEP,
                WaterCannonBlockEntity.yawIndex(yaw.get()), 1, v -> change(yaw, WaterCannonBlockEntity.yawFromIndex(v))));
        addRenderableWidget(new Slider(x, y + 48, 1, WaterCannonBlockEntity.RANGE_MAX, range.get(), 2, v -> change(range, v)));
        addRenderableWidget(Button.builder(Component.translatable("gui.done"), b -> onClose())
                .bounds(x, y + 76, W, 20).build());
    }

    @Override
    public void render(GuiGraphics g, int mouseX, int mouseY, float partialTick) {
        renderBackground(g);
        g.drawCenteredString(font, title, width / 2, height / 2 - 70, 0xFFFFFF);
        super.render(g, mouseX, mouseY, partialTick);
    }

    private static final class Slider extends AbstractSliderButton {
        private final int min;
        private final int max;
        /** 0 tilt, 1 pan, 2 range. */
        private final int kind;
        private final java.util.function.IntConsumer set;
        private int last;

        Slider(int x, int y, int min, int max, int value, int kind, java.util.function.IntConsumer set) {
            super(x, y, W, 20, Component.empty(), (Mth.clamp(value, min, max) - min) / (double) (max - min));
            this.min = min;
            this.max = max;
            this.kind = kind;
            this.set = set;
            this.last = current();
            updateMessage();
        }

        private int current() {
            return Mth.clamp(min + (int) Math.round(value * (max - min)), min, max);
        }

        @Override
        protected void updateMessage() {
            int v = current();
            if (kind == 0) setMessage(Component.translatable("screen.stagetents.cannon_pitch", WaterCannonBlock.elevation(v)));
            else if (kind == 1) setMessage(Component.translatable("screen.stagetents.cannon_yaw", WaterCannonBlockEntity.yawFromIndex(v)));
            else setMessage(Component.translatable("screen.stagetents.cannon_range", WaterCannonBlockEntity.metres(v)));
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

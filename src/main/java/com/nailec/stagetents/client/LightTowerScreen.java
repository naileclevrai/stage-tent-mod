package com.nailec.stagetents.client;

import com.nailec.stagetents.furniture.LightTowerBlock;
import com.nailec.stagetents.furniture.LightTowerBlockEntity;
import com.nailec.stagetents.network.ConfigureLightTowerPacket;
import com.nailec.stagetents.network.ModNetwork;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.AbstractSliderButton;
import net.minecraft.client.gui.components.Button;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.util.Mth;

/** Mast height, the way the lamp bank turns, and how far the floods tilt down. */
public class LightTowerScreen extends LiveSettingsScreen {
    private static final int W = 230;

    private final LiveSetting<Integer> mast = fromState(6,
            s -> s.getBlock() instanceof LightTowerBlock ? s.getValue(LightTowerBlock.HEIGHT) : null);
    private final LiveSetting<Integer> yaw = fromEntity(0, LightTowerBlockEntity.class, LightTowerBlockEntity::yaw);
    private final LiveSetting<Integer> tilt = fromEntity(20, LightTowerBlockEntity.class, LightTowerBlockEntity::tilt);

    public LightTowerScreen(BlockPos pos) {
        super(pos, Component.translatable("block.stagetents.light_tower"));
    }

    @Override
    protected void send() {
        ModNetwork.CHANNEL.sendToServer(new ConfigureLightTowerPacket(pos, mast.get(), tilt.get(), yaw.get()));
    }

    @Override
    protected void init() {
        super.init();
        int x = (width - W) / 2;
        int y = height / 2 - 46;
        addRenderableWidget(new IntSlider(x, y, LightTowerBlock.MIN_HEIGHT, LightTowerBlock.MAX_HEIGHT, 1, mast.get(),
                v -> Component.translatable("screen.stagetents.light_tower.height", v), v -> change(mast, v)));
        addRenderableWidget(new IntSlider(x, y + 24, LightTowerBlockEntity.YAW_MIN, LightTowerBlockEntity.YAW_MAX,
                LightTowerBlockEntity.YAW_STEP, yaw.get(),
                v -> Component.translatable("screen.stagetents.light_tower.yaw", v), v -> change(yaw, v)));
        addRenderableWidget(new IntSlider(x, y + 48, 0, LightTowerBlockEntity.TILT_MAX, LightTowerBlockEntity.TILT_STEP, tilt.get(),
                v -> Component.translatable("screen.stagetents.light_tower.tilt", v), v -> change(tilt, v)));
        addRenderableWidget(Button.builder(Component.translatable("gui.done"), b -> onClose())
                .bounds(x, y + 76, W, 20).build());
    }

    @Override
    public void render(GuiGraphics g, int mouseX, int mouseY, float partialTick) {
        renderBackground(g);
        g.drawCenteredString(font, title, width / 2, this.height / 2 - 68, 0xFFFFFF);
        super.render(g, mouseX, mouseY, partialTick);
    }

    private static final class IntSlider extends AbstractSliderButton {
        private final int min;
        private final int max;
        private final int step;
        private final java.util.function.IntFunction<Component> label;
        private final java.util.function.IntConsumer set;
        private int last;

        IntSlider(int x, int y, int min, int max, int step, int value,
                  java.util.function.IntFunction<Component> label, java.util.function.IntConsumer set) {
            super(x, y, W, 20, Component.empty(), (Mth.clamp(value, min, max) - min) / (double) (max - min));
            this.min = min;
            this.max = max;
            this.step = step;
            this.label = label;
            this.set = set;
            this.last = current();
            updateMessage();
        }

        private int current() {
            int raw = min + (int) Math.round(value * (max - min));
            int snapped = Math.round(raw / (float) step) * step;
            return Mth.clamp(snapped, min, max);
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

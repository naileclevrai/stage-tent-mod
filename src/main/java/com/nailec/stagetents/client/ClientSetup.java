package com.nailec.stagetents.client;

import com.nailec.stagetents.ModRegistry;
import com.nailec.stagetents.StageTents;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraft.client.renderer.entity.NoopRenderer;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.DyeColor;
import net.minecraft.world.level.block.state.BlockState;
import com.nailec.stagetents.furniture.FurnitureBlock;
import com.nailec.stagetents.furniture.WaterCannonBlock;
import net.minecraftforge.client.event.EntityRenderersEvent;
import net.minecraftforge.client.event.ModelEvent;
import net.minecraftforge.client.event.RegisterColorHandlersEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;

@Mod.EventBusSubscriber(modid = StageTents.MOD_ID, bus = Mod.EventBusSubscriber.Bus.MOD, value = Dist.CLIENT)
public final class ClientSetup {
    private ClientSetup() {}

    @SubscribeEvent
    public static void reloadListeners(net.minecraftforge.client.event.RegisterClientReloadListenersEvent event) {
        event.registerReloadListener((net.minecraft.server.packs.resources.ResourceManagerReloadListener)
                manager -> RenderDiagnostics.clearCaches());
    }

    @SubscribeEvent
    public static void registerRenderers(EntityRenderersEvent.RegisterRenderers event) {
        event.registerBlockEntityRenderer(ModRegistry.TENT_BE.get(), TentRenderer::new);
        event.registerEntityRenderer(ModRegistry.SEAT.get(), NoopRenderer::new);
        event.registerBlockEntityRenderer(ModRegistry.TURNSTILE_BE.get(), TurnstileRenderer::new);
        event.registerBlockEntityRenderer(ModRegistry.DRAPE_BE.get(), DrapeRenderer::new);
        event.registerBlockEntityRenderer(ModRegistry.WATER_CANNON_BE.get(), WaterCannonRenderer::new);
        event.registerBlockEntityRenderer(ModRegistry.LIGHT_TOWER_BE.get(), LightTowerRenderer::new);
        event.registerBlockEntityRenderer(ModRegistry.CONTROL_TOWER_BE.get(), ControlTowerRenderer::new);
        event.registerBlockEntityRenderer(ModRegistry.MACHINE_BE.get(), MachineRenderer::new);
        event.registerBlockEntityRenderer(ModRegistry.FESTOON_BE.get(), FestoonRenderer::new);
        event.registerBlockEntityRenderer(ModRegistry.DRINKS_FRIDGE_BE.get(), DrinksFridgeRenderer::new);
        event.registerBlockEntityRenderer(ModRegistry.DRAFT_BE.get(), DraftHoseRenderer::new);
        event.registerBlockEntityRenderer(ModRegistry.POWER_NODE_BE.get(), PowerNodeRenderer::new);
    }

    /** The barrel is not in the blockstate: it is turned by {@link WaterCannonRenderer}. */
    @SubscribeEvent
    public static void registerModels(ModelEvent.RegisterAdditional event) {
        for (int pitch = 0; pitch <= WaterCannonBlock.MAX; pitch++) {
            event.register(WaterCannonRenderer.barrelModel(pitch));
        }
        event.register(LightTowerRenderer.sectionModel());
        event.register(LightTowerRenderer.yokeModel());
        event.register(LightTowerRenderer.lampModel());
    }

    /** Furniture: tint index 0 is the dyed part (tablecloth, cushion, front panel). */
    @SubscribeEvent
    public static void blockColors(RegisterColorHandlersEvent.Block event) {
        event.register((state, level, pos, tint) -> tint == 0 ? dyeTint(state) : -1,
                ModRegistry.ROUND_TABLE.get(), ModRegistry.STANDING_TABLE.get(), ModRegistry.BANQUET_CHAIR.get(),
                ModRegistry.BAR_COUNTER.get(), ModRegistry.BLEACHER.get(), ModRegistry.FOLDING_CHAIR.get(),
                ModRegistry.BAR_STOOL.get(), ModRegistry.STANCHION.get(), ModRegistry.BLEACHER_AISLE.get(),
                ModRegistry.STAGE_DECK.get(), ModRegistry.STAGE_STAIRS.get(), ModRegistry.STAGE_RAMP.get(),
                ModRegistry.CYCLORAMA.get(), ModRegistry.FLIGHT_CASE.get(), ModRegistry.FLIGHT_CASE_TRUNK.get(),
                ModRegistry.FLIGHT_CASE_TALL.get(), ModRegistry.FLIGHT_CASE_XL.get(), ModRegistry.GENERATOR.get(),
                ModRegistry.SITE_TOILET.get(), ModRegistry.SITE_FENCE.get(), ModRegistry.ORIFLAMME.get(),
                ModRegistry.WATER_CANNON.get(), ModRegistry.POWER_RACK.get(), ModRegistry.LIGHT_TOWER.get(),
                ModRegistry.CONTROL_TOWER.get(), ModRegistry.PARASOL.get(), ModRegistry.PICNIC_TABLE.get(),
                ModRegistry.PATIO_HEATER.get(), ModRegistry.PLANCHA.get(), ModRegistry.MENU_BOARD.get());
    }

    /** Dyed part of a prop. The 3D item uses tint 0; a leftover pixel icon uses tint 1. */
    @SubscribeEvent
    public static void itemColors(RegisterColorHandlersEvent.Item event) {
        Item[] items = {ModRegistry.STAGE_DECK_ITEM.get(), ModRegistry.STAGE_STAIRS_ITEM.get(), ModRegistry.STAGE_RAMP_ITEM.get(),
                ModRegistry.CYCLORAMA_ITEM.get(), ModRegistry.FLIGHT_CASE_ITEM.get(), ModRegistry.FLIGHT_CASE_TRUNK_ITEM.get(),
                ModRegistry.FLIGHT_CASE_TALL_ITEM.get(), ModRegistry.FLIGHT_CASE_XL_ITEM.get(), ModRegistry.GENERATOR_ITEM.get(),
                ModRegistry.SITE_TOILET_ITEM.get(), ModRegistry.SITE_FENCE_ITEM.get(), ModRegistry.ORIFLAMME_ITEM.get(),
                ModRegistry.FRISE_ITEM.get(), ModRegistry.PENDRILLON_ITEM.get(), ModRegistry.CURTAIN_ITEM.get(),
                ModRegistry.ROUND_TABLE_ITEM.get(), ModRegistry.STANDING_TABLE_ITEM.get(), ModRegistry.BANQUET_CHAIR_ITEM.get(),
                ModRegistry.FOLDING_CHAIR_ITEM.get(), ModRegistry.BAR_STOOL_ITEM.get(), ModRegistry.BAR_COUNTER_ITEM.get(),
                ModRegistry.BLEACHER_ITEM.get(), ModRegistry.BLEACHER_AISLE_ITEM.get(), ModRegistry.STANCHION_ITEM.get(),
                ModRegistry.WATER_CANNON_ITEM.get(), ModRegistry.POWER_RACK_ITEM.get(), ModRegistry.LIGHT_TOWER_ITEM.get(),
                ModRegistry.CONTROL_TOWER_ITEM.get(), ModRegistry.PARASOL_ITEM.get(), ModRegistry.PATIO_HEATER_ITEM.get(),
                ModRegistry.PLANCHA_ITEM.get(), ModRegistry.MENU_BOARD_ITEM.get(), ModRegistry.FESTOON_ITEM.get(),
                ModRegistry.PICNIC_TABLE_ITEM.get()};
        event.register((stack, tint) -> {
            if ((tint != 0 && tint != 1) || !(stack.getItem() instanceof BlockItem block)) return -1;
            return dyeTint(block.getBlock().defaultBlockState());
        }, items);
    }

    private static int dyeTint(BlockState state) {
        DyeColor c = state.getValue(FurnitureBlock.COLOR);
        float[] f = c.getTextureDiffuseColors();
        return ((int) (f[0] * 255) << 16) | ((int) (f[1] * 255) << 8) | (int) (f[2] * 255);
    }
}

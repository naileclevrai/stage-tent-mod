package com.nailec.stagetents.client;

import com.mojang.logging.LogUtils;
import com.nailec.stagetents.StageTents;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.event.level.LevelEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;

/** Render-thread counters. Enable with -Dstagetents.renderDiagnostics=true; aggregate every 10 seconds. */
@Mod.EventBusSubscriber(modid = StageTents.MOD_ID, value = Dist.CLIENT)
public final class RenderDiagnostics {
    static final boolean ENABLED = Boolean.getBoolean("stagetents.renderDiagnostics");
    static final int FRIDGE_CANDIDATES=0, FRIDGE_DRAWN=1, FRIDGE_NEAR=2, FRIDGE_MID=3,
            FRIDGE_FAR=4, FRIDGE_QUADS=5, FRIDGE_HITS=6, FRIDGE_MISSES=7, FRIDGE_EVICTIONS=8,
            FRIDGE_BUILD_NS=9, FRIDGE_DRAW_NS=10, DRAPE_RUNS=11, DRAPE_EVALUATED=12,
            DRAPE_SUBMITTED=13, DRAPE_REBUILDS=14, DRAPE_RELIGHTS=15, DRAPE_BUILD_NS=16,
            DRAPE_DRAW_NS=17, FRIDGE_TOTAL_NS=18, DRAPE_TOTAL_NS=19, DRAPE_CULLED=20, FRIDGE_GPU_UPLOADS=21, FRIDGE_GPU_DRAWS=22, FRIDGE_CPU_VERTICES=23, TUBE_HITS=24, TUBE_BUILDS=25, TUBE_CULLED=26;
    private static final String[] NAMES = {"fridgeCandidates", "fridgeDrawn", "fridgeNear", "fridgeMid",
            "fridgeFar", "fridgeQuads", "fridgeHits", "fridgeMisses", "fridgeEvictions",
            "fridgeBuildNs", "fridgeDrawNs", "drapeRuns", "drapeEvaluatedVertices", "drapeSubmittedVertices",
            "drapeRebuilds", "drapeRelights", "drapeBuildNs", "drapeDrawNs", "fridgeTotalNs", "drapeTotalNs", "drapeCulledRuns", "fridgeGpuUploads", "fridgeGpuDraws", "fridgeCpuVertices", "tubeCacheHits", "tubeBuilds", "tubeCulled"};
    private static final long[] COUNTS = new long[NAMES.length];
    private static long since = System.nanoTime();
    private RenderDiagnostics() {}

    static void add(int counter, long amount) {
        if (ENABLED) COUNTS[counter] += amount;
    }

    static long start() { return ENABLED ? System.nanoTime() : 0; }

    static void elapsed(int counter, long start) {
        if (!ENABLED) return;
        long now = System.nanoTime();
        COUNTS[counter] += now - start;
        if (now - since < 10_000_000_000L) return;
        StringBuilder out = new StringBuilder("StageTents render intervalNs=").append(now - since);
        for (int i = 0; i < COUNTS.length; i++) {
            out.append(' ').append(NAMES[i]).append('=').append(COUNTS[i]);
        }
        out.append(" fridgeCacheReservedBytes=").append(DrinksFridgeRenderer.cacheBytes());
        out.append(" fridgeGpuBytes=").append(DrinksFridgeRenderer.gpuBytes());
        out.append(" tubeCacheBytes=").append(DraftHoseRenderer.cacheBytes());
        out.append(" drapeWorkspaceBytes=").append(DrapeRenderer.workspaceBytes());
        out.append(" drapeCachePayloadBytes=").append(DrapeRenderer.cacheBytes());
        LogUtils.getLogger().info("{}", out);
        java.util.Arrays.fill(COUNTS, 0);
        since = now;
    }

    @SubscribeEvent
    public static void beginRenderTick(net.minecraftforge.event.TickEvent.RenderTickEvent event) {
        if (event.phase == net.minecraftforge.event.TickEvent.Phase.START) DrapeRenderer.beginFrame();
    }

    @SubscribeEvent
    public static void unload(LevelEvent.Unload event) {
        if (event.getLevel().isClientSide()) clearCaches();
    }

    static void clearCaches() {
        DrinksFridgeRenderer.clearCache();
        DrapeRenderer.clearCache();
        DraftHoseRenderer.clearCache();
        MachineRenderer.clearCache();
        StageFold.clearCache();
        java.util.Arrays.fill(COUNTS, 0);
        since = System.nanoTime();
    }
}

package com.nailec.stagetents.client;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import com.mojang.math.Axis;
import com.nailec.stagetents.furniture.DrinksFridgeBlockEntity;
import com.nailec.stagetents.furniture.FurnitureBlock;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.LightTexture;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.blockentity.BlockEntityRenderer;
import net.minecraft.client.renderer.blockentity.BlockEntityRendererProvider;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.client.renderer.texture.TextureAtlasSprite;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.inventory.InventoryMenu;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.Vec3;
import org.joml.Matrix3f;
import org.joml.Matrix4f;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Random;

/**
 * Drinks behind the fridge glass, the LED strips and the lit header. The cabinet and the glass are block models;
 * only what changes per fridge is drawn here. Each layout seed is baked once into a {@link MeshKit.Mesh} and kept in
 * a bounded LRU cache. Distant contents use fewer radial segments; the rear rejection is unchanged.
 */
public class DrinksFridgeRenderer implements BlockEntityRenderer<DrinksFridgeBlockEntity> {
    public static final ResourceLocation HEADER = new ResourceLocation("stagetents", "block/props/fridge_header");
    private static final int CACHE_SIZE = 64;
    private static final long CACHE_BYTES = 48L * 1024 * 1024;
    private record Key(long seed, int sides) {}
    private static final Map<Key, Entry> CACHE = new LinkedHashMap<>(96, 0.75f, true);
    private static final Map<DrinksFridgeBlockEntity, ViewState> LODS = new java.util.WeakHashMap<>();
    private static final class ViewState {
        int sides = 8;
        Key key;
    }
    private static long cacheBytes;
    private static final class Entry implements AutoCloseable {
        final MeshKit.Mesh mesh;
        final FridgeGpu gpu;
        Entry(MeshKit.Mesh mesh) { this.mesh = mesh; this.gpu = new FridgeGpu(mesh); }
        long bytes() { return mesh.cpuBytes() + (long) mesh.quads * 4 * 36; }
        public void close() { gpu.close(); }
    }

    static long cacheBytes() { return cacheBytes; }
    static long gpuBytes() {
        long bytes = 0;
        for (Entry entry : CACHE.values()) bytes += entry.gpu.gpuBytes();
        return bytes;
    }

    static void clearCache() {
        CACHE.values().forEach(Entry::close);
        CACHE.clear();
        LODS.clear();
        cacheBytes = 0;
    }

    // Provisional distances in blocks; hysteresis prevents rapid switching at each boundary.
    static int selectSides(int previous, double distance) {
        if (previous == 8 && distance < 18) return 8;
        if (previous == 4 && distance > 29) return 4;
        if (distance < 16) return 8;
        if (distance > 32) return 4;
        return 6;
    }

    private static Entry cached(Key key) {
        Entry entry = CACHE.get(key);
        if (entry != null) {
            RenderDiagnostics.add(RenderDiagnostics.FRIDGE_HITS, 1);
            return entry;
        }
        RenderDiagnostics.add(RenderDiagnostics.FRIDGE_MISSES, 1);
        long start = RenderDiagnostics.start();
        entry = new Entry(build(key.seed(), key.sides()));
        RenderDiagnostics.elapsed(RenderDiagnostics.FRIDGE_BUILD_NS, start);
        if (entry.bytes() <= CACHE_BYTES) {
            CACHE.put(key, entry);
            cacheBytes += entry.bytes();
            var it = CACHE.entrySet().iterator();
            while (CACHE.size() > CACHE_SIZE || cacheBytes > CACHE_BYTES) {
                Entry oldest = it.next().getValue();
                cacheBytes -= oldest.bytes();
                oldest.close();
                it.remove();
                RenderDiagnostics.add(RenderDiagnostics.FRIDGE_EVICTIONS, 1);
            }
        }
        return entry;
    }

    // Inside of the cabinet, model space (front at -z), see tools/props/fridge.py.
    static final double IN_X0 = 0.099, IN_X1 = 0.901, IN_Z0 = 0.115;
    /** Top of the wire under each compartment, bottom to top, and the ceiling. */
    static final double[] SHELVES = {0.150, 0.452, 0.742, 1.032, 1.322};
    static final double CEILING = 1.585;
    /** Header face, model space. */
    static final double HEAD_X0 = 0.075, HEAD_X1 = 0.925, HEAD_Y0 = 1.635, HEAD_Y1 = 1.925, HEAD_Z = 0.053;

    public DrinksFridgeRenderer(BlockEntityRendererProvider.Context ctx) {}

    @Override
    public void render(DrinksFridgeBlockEntity be, float partialTick, PoseStack ps, MultiBufferSource buffers, int light, int overlay) {
        long start = RenderDiagnostics.start();
        try {
            renderContents(be, partialTick, ps, buffers, light, overlay);
        } finally {
            RenderDiagnostics.elapsed(RenderDiagnostics.FRIDGE_TOTAL_NS, start);
        }
    }

    private void renderContents(DrinksFridgeBlockEntity be, float partialTick, PoseStack ps, MultiBufferSource buffers, int light, int overlay) {
        RenderDiagnostics.add(RenderDiagnostics.FRIDGE_CANDIDATES, 1);
        BlockState state = be.getBlockState();
        if (!state.hasProperty(FurnitureBlock.FACING)) return;
        Direction facing = state.getValue(FurnitureBlock.FACING);
        BlockPos pos = be.getBlockPos();
        Vec3 cam = Minecraft.getInstance().gameRenderer.getMainCamera().getPosition();
        double cx = pos.getX() + 0.5, cy = pos.getY() + 1.0, cz = pos.getZ() + 0.5;
        // Nothing inside is visible from behind the door.
        double nx = facing.getStepX(), nz = facing.getStepZ();
        double front = (cam.x - cx - nx * 0.44) * nx + (cam.z - cz - nz * 0.44) * nz;
        if (front <= 0) return;
        double dx = cam.x - cx, dy = cam.y - cy, dz = cam.z - cz;
        double distance = Math.sqrt(dx * dx + dy * dy + dz * dz);
        RenderDiagnostics.add(RenderDiagnostics.FRIDGE_DRAWN, 1);

        ps.pushPose();
        ps.translate(0.5, 0, 0.5);
        ps.mulPose(Axis.YP.rotationDegrees(-facing.toYRot() + 180));
        ps.translate(-0.5, 0, -0.5);
        var atlas = Minecraft.getInstance().getModelManager().getAtlas(InventoryMenu.BLOCK_ATLAS);
        VertexConsumer vc = buffers.getBuffer(RenderType.entityCutout(InventoryMenu.BLOCK_ATLAS));
        header(ps, vc, atlas.getSprite(HEADER));
        if (distance > 48) {
            RenderDiagnostics.add(RenderDiagnostics.FRIDGE_QUADS, 1);
            ps.popPose();
            return;
        }
        // The cabinet light keeps the drinks readable at night.
        int lit = LightTexture.pack(Math.max(LightTexture.block(light), 12), LightTexture.sky(light));
        ViewState shown = LODS.computeIfAbsent(be, ignored -> new ViewState());
        int sides = selectSides(shown.sides, distance);
        shown.sides = sides;
        long seed = be.layoutSeed();
        if (shown.key == null || shown.key.seed() != seed || shown.key.sides() != sides) shown.key = new Key(seed, sides);
        Entry entry = cached(shown.key);
        MeshKit.Mesh mesh = entry.mesh;
        RenderDiagnostics.add(RenderDiagnostics.FRIDGE_QUADS, mesh.quads + 1L);
        RenderDiagnostics.add(sides == 8 ? RenderDiagnostics.FRIDGE_NEAR
                : sides == 6 ? RenderDiagnostics.FRIDGE_MID : RenderDiagnostics.FRIDGE_FAR, 1);
        long drawStart = RenderDiagnostics.start();
        if (!entry.gpu.draw(ps.last(), atlas.getSprite(MeshKit.PLAIN), atlas.getSprite(MeshKit.DECALS), lit)) {
            mesh.draw(ps.last(), vc, atlas.getSprite(MeshKit.PLAIN), atlas.getSprite(MeshKit.DECALS), lit);
            RenderDiagnostics.add(RenderDiagnostics.FRIDGE_CPU_VERTICES, (long) mesh.quads * 4);
        }
        // A single mesh larger than the budget must never retain an untracked GPU buffer.
        if (entry.bytes() > CACHE_BYTES) entry.close();
        RenderDiagnostics.elapsed(RenderDiagnostics.FRIDGE_DRAW_NS, drawStart);
        ps.popPose();
    }

    /** The header again, just in front of the model's, at full brightness: a backlit sign. */
    private static void header(PoseStack ps, VertexConsumer vc, TextureAtlasSprite s) {
        Matrix4f m = ps.last().pose();
        Matrix3f n = ps.last().normal();
        float z = (float) (HEAD_Z - 0.0015);
        float x0 = (float) HEAD_X0, x1 = (float) HEAD_X1, y0 = (float) HEAD_Y0, y1 = (float) HEAD_Y1;
        // Seen from -z, the left of the picture is +x.
        vertex(vc, m, n, x1, y0, z, s.getU0(), s.getV1());
        vertex(vc, m, n, x0, y0, z, s.getU1(), s.getV1());
        vertex(vc, m, n, x0, y1, z, s.getU1(), s.getV0());
        vertex(vc, m, n, x1, y1, z, s.getU0(), s.getV0());
    }

    private static void vertex(VertexConsumer vc, Matrix4f m, Matrix3f n, float x, float y, float z, float u, float v) {
        vc.vertex(m, x, y, z).color(255, 255, 255, 255).uv(u, v).overlayCoords(OverlayTexture.NO_OVERLAY)
                .uv2(LightTexture.FULL_BRIGHT).normal(n, 0, 1, 0).endVertex();
    }

    // ------------------------------------------------------------------ layout

    private enum Kind {
        CAN(0.033, 0.122), SLIM(0.0275, 0.155), GLASS(0.031, 0.205), PET(0.036, 0.215), BIG(0.047, 0.275);

        final double r, h;

        Kind(double r, double h) {
            this.r = r;
            this.h = h;
        }
    }

    /** A product: body (can paint or liquid), label band, cap or rim. */
    private record Flavour(int body, int band, int cap) {}

    private static final int SILVER = 0xFFC9CDD3;
    private static final Flavour[] FLAVOURS = {
            new Flavour(0xFF6A2C9A, 0xFFF4EEFA, 0xFFE0C04A), // NaileCola original
            new Flavour(0xFF6A2C9A, 0xFFF4EEFA, 0xFFE0C04A), // twice: the house brand sells most
            new Flavour(0xFF1D1B24, 0xFF9B59D0, 0xFF2A2833), // zero
            new Flavour(0xFF9B59D0, 0xFFFFFFFF, 0xFF6A2C9A), // grape
            new Flavour(0xFFF08A1C, 0xFFFFF1C4, 0xFFF4F4F4), // orange
            new Flavour(0xFF7CC242, 0xFFF2F9E0, 0xFF2F8A3C), // lemon-lime
            new Flavour(0xFFD23048, 0xFFFFE3E8, 0xFF8E1A2C), // red berry
            new Flavour(0xFF2F6FD8, 0xFFC9CDD3, 0xFF1A2E66), // blue energy
            new Flavour(0xFFE86AA8, 0xFFFFFFFF, 0xFFB43C7C), // pink lemonade
            new Flavour(0xFFC77A22, 0xFFF6E6C8, 0xFF7A3E12), // iced tea
            new Flavour(0xFFBFE3F2, 0xFF3C8CD0, 0xFF2F6FD8), // water
    };
    /** Cola-filled glass and PET bottles of the house brand: dark liquid, purple label. */
    private static final Flavour COLA_BOTTLE = new Flavour(0xFF3A1A0E, 0xFF6A2C9A, 0xFFD8D8DC);

    static MeshKit.Mesh build(long seed) {
        return build(seed, 8);
    }

    static MeshKit.Mesh build(long seed, int sides) {
        MeshKit.Builder b = new MeshKit.Builder();
        // LED strips down both edges of the glass.
        for (double x : new double[]{0.122, 0.870}) {
            b.box(x, SHELVES[0], IN_Z0 + 0.004, x + 0.008, CEILING - 0.01, IN_Z0 + 0.014, 0xFFF6F2FF, MeshKit.GLOW);
        }
        for (int s = 0; s < SHELVES.length; s++) {
            double floor = SHELVES[s];
            double room = (s + 1 < SHELVES.length ? SHELVES[s + 1] - 0.012 : CEILING) - floor;
            shelf(b, new Random(seed * 31 + s * 0x632BE59BD9B4E019L), s, floor, room, sides);
        }
        return b.finish();
    }

    private static Kind pickKind(Random r, int shelf, double room) {
        Kind k;
        if (shelf == 0) {
            float f = r.nextFloat();
            k = f < 0.55f ? Kind.BIG : f < 0.8f ? Kind.PET : Kind.CAN;
        } else {
            float f = r.nextFloat();
            k = f < 0.36f ? Kind.CAN : f < 0.52f ? Kind.SLIM : f < 0.72f ? Kind.GLASS : Kind.PET;
        }
        return k.h > room ? Kind.CAN : k;
    }

    private static void shelf(MeshKit.Builder b, Random r, int shelf, double floor, double room, int sides) {
        boolean mixed = r.nextFloat() < 0.2f;
        Kind shelfKind = pickKind(r, shelf, room);
        int groups = 1 + r.nextInt(3);
        // A shelf now and then has been raided.
        float emptyFront = r.nextFloat() < 0.18f ? 0.35f : 0.07f;
        double x = IN_X0 + 0.006;
        for (int g = 0; g < groups; g++) {
            Kind kind = mixed ? pickKind(r, shelf, room) : shelfKind;
            int pick = r.nextInt(FLAVOURS.length);
            boolean bottle = kind == Kind.GLASS || kind == Kind.PET || kind == Kind.BIG;
            Flavour fl = bottle && pick < 2 ? COLA_BOTTLE : FLAVOURS[pick];
            boolean stacked = kind == Kind.CAN && room >= 2 * Kind.CAN.h + 0.01 && r.nextFloat() < 0.5f;
            double gap = 0.003 + r.nextDouble() * 0.004;
            int count = g == groups - 1 ? 99 : 2 + r.nextInt(4);
            double frontZ = IN_Z0 + 0.022 + kind.r;
            double backZ = frontZ + kind.r * 2 + 0.008;
            for (int i = 0; i < count && x + kind.r * 2 <= IN_X1 - 0.004; i++) {
                double cx = x + kind.r + (r.nextDouble() - 0.5) * 0.003;
                boolean frontGap = r.nextFloat() < emptyFront;
                boolean backGap = r.nextFloat() < 0.05f;
                double jz = (r.nextDouble() - 0.5) * 0.008;
                if (!frontGap) drink(b, kind, fl, cx, floor, frontZ + jz, stacked, false, sides);
                if (!backGap) drink(b, kind, fl, cx, floor, backZ + jz, stacked, !frontGap, sides);
                x += kind.r * 2 + gap;
            }
            x += 0.004;
        }
    }

    /** One drink standing at (cx, y, cz). {@code topOnly} draws just what shows above the one in front. */
    private static void drink(MeshKit.Builder b, Kind k, Flavour f, double cx, double y, double cz, boolean stacked, boolean topOnly, int sides) {
        double r = k.r, h = k.h;
        switch (k) {
            case CAN, SLIM -> {
                for (int level = 0; level < (stacked ? 2 : 1); level++) {
                    double y0 = y + level * (h + 0.002);
                    if (!topOnly || level == (stacked ? 1 : 0)) {
                        double[] ys = {y0, y0 + 0.008, y0 + h * 0.42, y0 + h * 0.62, y0 + h - 0.013, y0 + h};
                        double[] rs = {r * 0.86, r, r, r, r, r * 0.84};
                        int[] cs = {SILVER, f.body(), f.band(), f.body(), SILVER};
                        lathe(b, cx, cz, ys, rs, cs, topOnly ? 3 : 0, sides);
                        lid(b, cx, ys[5], cz, r * 0.84, SILVER, sides);
                    }
                }
            }
            default -> {
                boolean glass = k == Kind.GLASS;
                double neck = glass ? r * 0.38 : r * 0.42;
                double body = h * (glass ? 0.55 : 0.62);
                double[] ys = {y, y + h * 0.05, y + body * 0.45, y + body * 0.85, y + body, y + h * 0.88, y + h * 0.9, y + h};
                double[] rs = {r * 0.9, r, r, r, r * 0.96, neck, neck * 1.25, neck * 1.25};
                int liquid = f.body();
                int[] cs = {liquid, liquid, f.band(), liquid, shade(liquid, 0.9f), f.cap(), f.cap()};
                lathe(b, cx, cz, ys, rs, cs, topOnly ? 4 : 0, sides);
                lid(b, cx, ys[7], cz, neck * 1.25, f.cap(), sides);
            }
        }
    }

    private static int shade(int c, float f) {
        return MeshKit.shade(c, f);
    }

    private static final int SIDES = 8;
    private static final double[] COS = new double[SIDES + 1], SIN = new double[SIDES + 1];

    private static double[] ring(int sides, boolean sine) {
        double[] values = new double[sides + 1];
        for (int i = 0; i <= sides; i++) {
            double a = Math.PI * 2 * i / sides + Math.PI / sides;
            values[i] = sine ? Math.sin(a) : Math.cos(a);
        }
        return values;
    }
    private static final double[] COS6 = ring(6, false), SIN6 = ring(6, true);
    private static final double[] COS4 = ring(4, false), SIN4 = ring(4, true);

    static {
        for (int i = 0; i <= SIDES; i++) {
            double a = Math.PI * 2 * i / SIDES + Math.PI / SIDES;
            COS[i] = Math.cos(a);
            SIN[i] = Math.sin(a);
        }
    }

    /**
     * Banded surface of revolution: ring i runs from ys[i] (radius rs[i]) to ys[i+1] in colour cs[i]. Faces turned
     * towards the back of the fridge are never seen through the door and are left out.
     */
    private static void lathe(MeshKit.Builder b, double cx, double cz, double[] ys, double[] rs, int[] cs, int from, int sides) {
        double[] cos = sides == 8 ? COS : sides == 6 ? COS6 : COS4;
        double[] sin = sides == 8 ? SIN : sides == 6 ? SIN6 : SIN4;
        for (int i = 0; i < sides; i++) {
            double mid = Math.sin(Math.PI * 2 * (i + 0.5) / sides + Math.PI / sides);
            if (mid > 0.45) continue;
            for (int band = from; band < cs.length; band++) {
                double y0 = ys[band], y1 = ys[band + 1], r0 = rs[band], r1 = rs[band + 1];
                b.quad(cx + cos[i + 1] * r0, y0, cz + sin[i + 1] * r0, cx + cos[i] * r0, y0, cz + sin[i] * r0,
                        cx + cos[i] * r1, y1, cz + sin[i] * r1, cx + cos[i + 1] * r1, y1, cz + sin[i + 1] * r1,
                        cs[band], MeshKit.PAINT);
            }
        }
    }

    /** Flat octagonal top, as three quads. */
    private static void lid(MeshKit.Builder b, double cx, double y, double cz, double r, int col, int sides) {
        if (sides != 8) {
            double[] cos = sides == 6 ? COS6 : COS4, sin = sides == 6 ? SIN6 : SIN4;
            int[][] faces = sides == 6 ? new int[][]{{0, 1, 2, 3}, {0, 3, 4, 5}}
                    : new int[][]{{0, 1, 2, 3}};
            for (int[] q : faces) {
                b.quad(cx + cos[q[0]] * r, y, cz + sin[q[0]] * r,
                        cx + cos[q[3]] * r, y, cz + sin[q[3]] * r,
                        cx + cos[q[2]] * r, y, cz + sin[q[2]] * r,
                        cx + cos[q[1]] * r, y, cz + sin[q[1]] * r, col, MeshKit.PAINT);
            }
            return;
        }
        int[][] fan = {{0, 1, 2, 3}, {0, 3, 4, 7}, {4, 5, 6, 7}};
        for (int[] q : fan) {
            b.quad(cx + COS[q[0]] * r, y, cz + SIN[q[0]] * r, cx + COS[q[3]] * r, y, cz + SIN[q[3]] * r,
                    cx + COS[q[2]] * r, y, cz + SIN[q[2]] * r, cx + COS[q[1]] * r, y, cz + SIN[q[1]] * r, col, MeshKit.PAINT);
        }
    }
}

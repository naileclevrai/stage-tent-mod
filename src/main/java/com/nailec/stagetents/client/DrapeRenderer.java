package com.nailec.stagetents.client;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import com.mojang.math.Axis;
import com.nailec.stagetents.furniture.ConnectedFurnitureBlock;
import com.nailec.stagetents.furniture.CurtainBlock;
import com.nailec.stagetents.furniture.DrapeBlockEntity;
import com.nailec.stagetents.furniture.FriseBlock;
import com.nailec.stagetents.furniture.FurnitureBlock;
import com.nailec.stagetents.furniture.PendrillonBlock;
import net.minecraft.util.Mth;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.LevelRenderer;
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
import net.minecraft.world.item.DyeColor;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.state.BlockState;
import org.joml.Matrix3f;
import org.joml.Matrix4f;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * One pleated cloth for a whole run, hung on one pipe. A frise is a short border with a scalloped hem. A pendrillon
 * is a full leg with a gathered heading. Neighbours move together because the mesh is built once, across every block.
 *
 * <p>The mesh is built once per run and kept. Only the wind moves it, and every wind term is a sine of time plus a
 * per-vertex phase, so it is stored as two or three coefficients per vertex and a frame costs three multiply-adds per
 * vertex. Light is sampled per block cell, not per quad, and refreshed every few ticks. Each quad sends only the face
 * that looks at the camera, and far runs skip rows.
 */
public class DrapeRenderer implements BlockEntityRenderer<DrapeBlockEntity> {
    private static final ResourceLocation WOOL = new ResourceLocation("minecraft", "block/white_wool");
    private static final ResourceLocation IRON = new ResourceLocation("minecraft", "block/iron_block");
    private static final int PIPE = 0xFFD0D4D8;
    private static final int GOLD = 0xFFE1C36A;
    private static final int GOLD_DIM = 0xFFC49A3E;
    private static final int GOLD_DEEP = 0xFFA67C28;
    private static final float PIPE_Y = 0.94F;
    private static final float Z = 0.42F;
    private static final float PIPE_R = 0.035F;
    /** The back of the cloth is the front shifted straight back by this much. */
    private static final float BACK = 0.012F;
    /**
     * A joined edge reaches this far under its neighbour, so the seam has no crack between rows that do not line up.
     * The left edge sits a little behind and the right edge a little in front, so the two flaps never z-fight.
     */
    private static final float JOIN_LAP = 0.04F;
    private static final float JOIN_DZ = 0.012F;
    /** Ticks between light refreshes of a cached mesh. */
    private static final int LIGHT_EVERY = 10;
    /** Shown parting and tie, eased toward the block setting. Keyed by the start of the run. */
    private static final Map<Long, Motion> MOTION = new HashMap<>();

    private static final class Motion {
        float part, tie, time;
        long lastUsed;
    }
    private static final Map<Long, Mesh> MESHES = new HashMap<>();
    private static long lastSweep;

    /** Which run was already drawn this frame. The foot is submitted twice (chunk pass and off-screen pass). */
    private static double frameId = Double.NaN;
    private static final Set<Long> drawn = new HashSet<>();

    /** View-space scratch for one sheet. Rendering is single threaded. */
    private static float[] vx = new float[0], vy = new float[0], vz = new float[0], lz = new float[0];
    private static int[] rowList = new int[0];

    public DrapeRenderer(BlockEntityRendererProvider.Context ctx) {}

    @Override
    public boolean shouldRenderOffScreen(DrapeBlockEntity be) {
        return true;
    }

    @Override
    public int getViewDistance() {
        return 256;
    }

    @Override
    public void render(DrapeBlockEntity be, float partialTick, PoseStack ps, MultiBufferSource buffers, int light, int overlay) {
        Level level = be.getLevel();
        BlockState state = be.getBlockState();
        if (level == null) return;
        boolean frise = state.getBlock() instanceof FriseBlock;
        boolean curtain = state.getBlock() instanceof CurtainBlock;
        if (!frise && !curtain && !(state.getBlock() instanceof PendrillonBlock)) return;

        List<BlockPos> run = be.run();
        int index = be.runIndex();
        if (index < 0 || run.isEmpty()) return;
        long gameTime = level.getGameTime();
        double id = gameTime + partialTick;
        if (id != frameId) {
            frameId = id;
            drawn.clear();
        }
        long key = run.get(0).asLong();
        if (!drawn.add(key)) return;
        sweep(gameTime);

        float time = gameTime + partialTick;
        float part = 0, tie = 0;
        // The first block of the run speaks for all of it, whichever block happens to draw this frame.
        DrapeBlockEntity src = level.getBlockEntity(run.get(0)) instanceof DrapeBlockEntity first ? first : be;
        if (curtain) {
            Motion shown = motion(key, src, time, gameTime);
            part = shown.part;
            tie = shown.tie;
        }
        int settings = (be.joins() << 16) | (curtain ? (src.drop() << 8) | (src.open() << 4) | src.mode().ordinal() : 0);
        Mesh mesh = mesh(level, key, run, state, settings, part, tie, gameTime);

        VertexConsumer vc = buffers.getBuffer(RenderType.entityCutoutNoCull(InventoryMenu.BLOCK_ATLAS));
        Direction facing = state.getValue(FurnitureBlock.FACING);
        ps.pushPose();
        ps.translate(0.5, 0, 0.5);
        ps.mulPose(Axis.YP.rotationDegrees(-facing.toYRot() + 180));
        ps.translate(-0.5, 0, -0.5);
        // Model +X runs toward the right-hand neighbour; the mesh starts at the first block of the run.
        ps.translate(-index, 0, 0);
        emit(vc, ps.last(), mesh, id, light);
        ps.popPose();
    }

    // ------------------------------------------------------------------------------------------------------------
    // Cache

    /** Settings that change the cloth. LEFT and RIGHT only say where the neighbours are, which the run already knows. */
    private static BlockState shapeKey(BlockState state) {
        if (state.hasProperty(ConnectedFurnitureBlock.LEFT)) {
            state = state.setValue(ConnectedFurnitureBlock.LEFT, false).setValue(ConnectedFurnitureBlock.RIGHT, false);
        }
        return state;
    }

    private static Mesh mesh(Level level, long key, List<BlockPos> run, BlockState state, int settings, float part, float tie, long gameTime) {
        BlockState shape = shapeKey(state);
        Mesh m = MESHES.get(key);
        if (m == null || m.level != level || m.size != run.size() || m.state != shape || m.settings != settings
                || m.part != part || m.tie != tie) {
            m = build(level, run.get(0), run.size(), state, (settings >> 8) & 0xFF, settings >> 16, part, tie);
            m.state = shape;
            m.settings = settings;
            MESHES.put(key, m);
            relight(m);
            m.lightTick = gameTime + Math.floorMod(key, LIGHT_EVERY);
        } else if (gameTime - m.lightTick >= LIGHT_EVERY || gameTime < m.lightTick - LIGHT_EVERY) {
            relight(m);
            m.lightTick = gameTime;
        }
        m.lastUsed = gameTime;
        return m;
    }

    /** Drop runs nobody has drawn for a while (broken, unloaded or out of sight). */
    private static void sweep(long gameTime) {
        if (Math.abs(gameTime - lastSweep) < 100) return;
        lastSweep = gameTime;
        Iterator<Mesh> it = MESHES.values().iterator();
        while (it.hasNext()) {
            if (Math.abs(gameTime - it.next().lastUsed) > 200) it.remove();
        }
        MOTION.values().removeIf(mo -> Math.abs(gameTime - mo.lastUsed) > 200);
    }

    private static void relight(Mesh m) {
        for (int i = 0; i < m.cellPos.length; i++) {
            m.cellLight[i] = LevelRenderer.getLightColor(m.level, BlockPos.of(m.cellPos[i]));
        }
    }

    /** Parting and tie ease toward the block setting. A fresh run starts where it already is. */
    private static Motion motion(long key, DrapeBlockEntity be, float time, long gameTime) {
        float partTarget = be.mode() == CurtainBlock.Mode.PARTED ? be.open() / (float) CurtainBlock.MAX_OPEN : 0F;
        float tieTarget = be.mode() == CurtainBlock.Mode.TIED ? 1F : 0F;
        Motion slot = MOTION.computeIfAbsent(key, k -> {
            Motion fresh = new Motion();
            fresh.part = partTarget;
            fresh.tie = tieTarget;
            fresh.time = time;
            return fresh;
        });
        slot.lastUsed = gameTime;
        if (slot.part == partTarget && slot.tie == tieTarget) {
            slot.time = time;
            return slot;
        }
        float dt = Mth.clamp(Math.abs(time - slot.time) / 20F, 0F, 0.1F);
        slot.time = time;
        float k = 1F - (float) Math.exp(-dt * 5.5F);
        slot.part += (partTarget - slot.part) * k;
        slot.tie += (tieTarget - slot.tie) * k;
        if (Math.abs(slot.part - partTarget) < 0.004F) slot.part = partTarget;
        if (Math.abs(slot.tie - tieTarget) < 0.004F) slot.tie = tieTarget;
        return slot;
    }

    // ------------------------------------------------------------------------------------------------------------
    // Mesh data

    /** A cached run: cloth sheets on a grid, flat-coloured solids, and the block cells their light comes from. */
    private static final class Mesh {
        Level level;
        int size;
        BlockState state;
        int settings;
        float part, tie;
        final List<Sheet> sheets = new ArrayList<>();
        float[] solids;
        int[] solidCells;
        int solidCount;
        long[] cellPos;
        int[] cellLight;
        long lightTick;
        long lastUsed;
        float cx, cy;
    }

    /**
     * One cloth grid. Vertex i = c * (rows + 1) + r. Its depth at time t is
     * {@code z0 + sa sin(w1 t) + sb cos(w1 t) + sc sin(w2 t + ph2)}.
     */
    private static final class Sheet {
        int cols, rows;
        float[] x, y, z0, sa, sb, sc, u, v, r, g, b;
        int[] quadCell;
        float w1, w2, ph2;
    }

    /** Collects geometry and gives each block cell one light slot. */
    private static final class Build {
        final Mesh mesh = new Mesh();
        final Level level;
        final BlockPos origin;
        final Direction right;
        final Map<Long, Integer> cells = new HashMap<>();
        final List<Long> cellList = new ArrayList<>();
        float[] solids = new float[20 * 64];
        int[] solidCells = new int[64];
        int solidCount;

        Build(Level level, BlockPos origin, Direction facing) {
            this.level = level;
            this.origin = origin;
            this.right = facing.getClockWise();
        }

        int cell(float localX, float y) {
            BlockPos at = origin.relative(right, (int) Math.floor(localX)).offset(0, (int) Math.floor(y), 0);
            long k = at.asLong();
            Integer i = cells.get(k);
            if (i == null) {
                i = cellList.size();
                cells.put(k, i);
                cellList.add(k);
            }
            return i;
        }

        /** A flat quad. {@code cell} -1 takes the block light of the block entity that draws the run. */
        void solid(float x0, float y0, float z0, float x1, float y1, float z1,
                   float x2, float y2, float z2, float x3, float y3, float z3,
                   int color, float nx, float ny, float nz, float u, float v, int cell) {
            float len = (float) Math.sqrt(nx * nx + ny * ny + nz * nz);
            if (len > 1e-6F) { nx /= len; ny /= len; nz /= len; }
            if (solidCount == solidCells.length) {
                solidCells = Arrays.copyOf(solidCells, solidCount * 2);
                solids = Arrays.copyOf(solids, solidCount * 2 * 20);
            }
            int o = solidCount * 20;
            float[] s = solids;
            s[o] = x0; s[o + 1] = y0; s[o + 2] = z0;
            s[o + 3] = x1; s[o + 4] = y1; s[o + 5] = z1;
            s[o + 6] = x2; s[o + 7] = y2; s[o + 8] = z2;
            s[o + 9] = x3; s[o + 10] = y3; s[o + 11] = z3;
            s[o + 12] = nx; s[o + 13] = ny; s[o + 14] = nz;
            s[o + 15] = ((color >> 16) & 255) / 255F;
            s[o + 16] = ((color >> 8) & 255) / 255F;
            s[o + 17] = (color & 255) / 255F;
            s[o + 18] = u; s[o + 19] = v;
            solidCells[solidCount++] = cell;
        }

        /** Turns filled grids into a sheet. Texture, colour and light cell are fixed here; only depth moves. */
        void sheet(TextureAtlasSprite sprite, float[][] xs, float[][] ys, float[][] zs, float[][] sa, float[][] sb,
                   float[][] sc, float[][] shade, float[] rgb, float w1, float w2, float ph2) {
            Sheet s = new Sheet();
            int cols = xs.length - 1;
            int rows = xs[0].length - 1;
            int n = (cols + 1) * (rows + 1);
            s.cols = cols;
            s.rows = rows;
            s.w1 = w1;
            s.w2 = w2;
            s.ph2 = ph2;
            s.x = new float[n]; s.y = new float[n]; s.z0 = new float[n];
            s.sa = new float[n]; s.sb = new float[n]; s.sc = new float[n];
            s.u = new float[n]; s.v = new float[n];
            s.r = new float[n]; s.g = new float[n]; s.b = new float[n];
            for (int c = 0; c <= cols; c++) {
                for (int r = 0; r <= rows; r++) {
                    int i = c * (rows + 1) + r;
                    float x = xs[c][r], y = ys[c][r];
                    s.x[i] = x;
                    s.y[i] = y;
                    s.z0[i] = zs[c][r];
                    s.sa[i] = sa == null ? 0 : sa[c][r];
                    s.sb[i] = sb == null ? 0 : sb[c][r];
                    s.sc[i] = sc == null ? 0 : sc[c][r];
                    float uf = x * 2F, vf = y * 2F;
                    uf -= (float) Math.floor(uf);
                    vf -= (float) Math.floor(vf);
                    s.u[i] = sprite.getU(uf * 16F);
                    s.v[i] = sprite.getV(vf * 16F);
                    int col = color(rgb, shade[c][r]);
                    s.r[i] = ((col >> 16) & 255) / 255F;
                    s.g[i] = ((col >> 8) & 255) / 255F;
                    s.b[i] = (col & 255) / 255F;
                }
            }
            s.quadCell = new int[cols * rows];
            for (int c = 0; c < cols; c++) {
                for (int r = 0; r < rows; r++) {
                    float yMid = (ys[c][r] + ys[c + 1][r] + ys[c][r + 1]) / 3F;
                    float xMid = (xs[c][r] + xs[c + 1][r]) * 0.5F;
                    s.quadCell[c * rows + r] = cell(xMid, yMid);
                }
            }
            mesh.sheets.add(s);
        }

        Mesh finish(int size) {
            Mesh m = mesh;
            m.level = level;
            m.size = size;
            m.solids = solids;
            m.solidCells = solidCells;
            m.solidCount = solidCount;
            m.cellPos = new long[cellList.size()];
            for (int i = 0; i < m.cellPos.length; i++) m.cellPos[i] = cellList.get(i);
            m.cellLight = new int[m.cellPos.length];
            m.cx = size * 0.5F;
            return m;
        }
    }

    // ------------------------------------------------------------------------------------------------------------
    // Building (same cloth as before, now in run-start coordinates: x runs 0 to size)

    /** @param joins bit 1 and 2: a run of the same drape hangs beside the left or right end at another height */
    private static Mesh build(Level level, BlockPos start, int size, BlockState state, int curtainDrop, int joins, float part, float tie) {
        Direction facing = state.getValue(FurnitureBlock.FACING);
        boolean frise = state.getBlock() instanceof FriseBlock;
        boolean curtain = state.getBlock() instanceof CurtainBlock;
        DyeColor dye = state.getValue(FurnitureBlock.COLOR);
        float[] rgb = dye.getTextureDiffuseColors();
        var atlas = Minecraft.getInstance().getModelManager().getAtlas(InventoryMenu.BLOCK_ATLAS);
        TextureAtlasSprite wool = atlas.getSprite(WOOL);
        TextureAtlasSprite iron = atlas.getSprite(IRON);

        Build b = new Build(level, start, facing);
        float x0 = 0;
        float x1 = size;
        float pipeY = curtain || frise ? PIPE_Y : state.getValue(PendrillonBlock.HEIGHT) - 0.06F;
        float hem;
        if (curtain) {
            float drop = CurtainBlock.length(curtainDrop);
            hem = PIPE_Y - PIPE_R - drop;
            curtain(b, wool, x0, x1, rgb, part, tie, drop, joins);
        } else if (frise) {
            float drop = FriseBlock.length(state.getValue(FriseBlock.DROP));
            hem = pipeY - PIPE_R - drop;
            cloth(b, wool, x0, x1, pipeY - PIPE_R, hem, 0.14F, true, rgb, true, joins);
        } else {
            hem = 0.02F;
            cloth(b, wool, x0, x1, pipeY - PIPE_R, hem, 0.24F, false, rgb, false, joins);
        }
        pipe(b, iron, x0 - 0.04F, x1 + 0.04F, pipeY);
        Mesh m = b.finish(size);
        m.cy = (pipeY + hem) * 0.5F;
        m.part = part;
        m.tie = tie;
        return m;
    }

    /**
     * @param head how far the gathered heading hangs below the pipe
     * @param scallop frise hem waves; a pendrillon keeps an almost straight hem
     */
    private static void cloth(Build b, TextureAtlasSprite sprite, float x0, float x1, float top, float hem, float head,
                              boolean scallop, float[] rgb, boolean border, int joins) {
        int span = Math.max(1, Math.round(x1 - x0));
        int cols = span * 8;
        float spanY = Math.max(0.2F, top - hem - head);
        float step = border ? Math.max(0.12F, spanY / 40F) : Math.max(0.4F, spanY / 48F);
        int body = Math.max(4, (int) Math.ceil(spanY / step));
        int rows = 4 + body;
        float[][] xs = new float[cols + 1][rows + 1];
        float[][] ys = new float[cols + 1][rows + 1];
        float[][] zs = new float[cols + 1][rows + 1];
        float[][] sa = new float[cols + 1][rows + 1];
        float[][] sb = new float[cols + 1][rows + 1];
        float[][] shade = new float[cols + 1][rows + 1];
        float windAmp = border ? 0.008F : 0.015F;
        for (int c = 0; c <= cols; c++) {
            float u = c / (float) cols;
            float x = x0 + (x1 - x0) * u;
            float pleat = (float) Math.sin(x * (Math.PI * 2 / 0.2));
            float gather = (float) Math.sin(x * (Math.PI * 2 / 0.1));
            float windSin = (float) Math.sin(x * 1.3F);
            float windCos = (float) Math.cos(x * 1.3F);
            for (int r = 0; r <= rows; r++) {
                float t = r / (float) rows;
                float y = top + (hem - top) * t;
                float fromPipe = top - y;
                float inHead = head <= 0 ? 0 : clamp(1F - fromPipe / head, 0, 1);
                float open = clamp((fromPipe - head * 0.35F) / Math.max(0.2F, top - hem), 0, 1);
                float z = Z + pleat * (0.015F + 0.07F * open) + gather * 0.04F * inHead * (1F - inHead) * 4F;
                // sin(w t + 1.3 x) = sin(w t) cos(1.3 x) + cos(w t) sin(1.3 x)
                float k = windAmp * open * joinCalm(x - x0, x1 - x, joins);
                if (scallop) y += (float) Math.sin(x * (Math.PI * 2 / 0.5)) * 0.055F * open * open;
                if (r == 0) {
                    y = top;
                    z = Z;
                    k = 0;
                }
                xs[c][r] = x + overlap(c, cols, joins);
                ys[c][r] = y;
                zs[c][r] = z + overlapZ(c, cols, joins);
                sa[c][r] = k * windCos;
                sb[c][r] = k * windSin;
                float ridge = 0.5F + 0.5F * (float) Math.cos(x * (Math.PI * 2 / 0.2));
                shade[c][r] = (0.55F + 0.45F * ridge) * (0.82F + 0.18F * (1F - open));
            }
        }
        b.sheet(sprite, xs, ys, zs, sa, sb, null, shade, rgb, 0.08F, 0, 0);
    }

    /** One round tube for the whole run. Flat metal, no second shell, no per-block joint. */
    private static void pipe(Build b, TextureAtlasSprite sprite, float x0, float x1, float y) {
        int sides = 12;
        float u = (sprite.getU0() + sprite.getU1()) * 0.5F;
        float v = (sprite.getV0() + sprite.getV1()) * 0.5F;
        for (int i = 0; i < sides; i++) {
            float a0 = (float) (Math.PI * 2 * i / sides);
            float a1 = (float) (Math.PI * 2 * (i + 1) / sides);
            float c0 = (float) Math.cos(a0), s0 = (float) Math.sin(a0);
            float c1 = (float) Math.cos(a1), s1 = (float) Math.sin(a1);
            float y0 = y + c0 * PIPE_R, z0 = Z + s0 * PIPE_R;
            float y1 = y + c1 * PIPE_R, z1 = Z + s1 * PIPE_R;
            float ny = (c0 + c1) * 0.5F, nz = (s0 + s1) * 0.5F;
            b.solid(x0, y0, z0, x0, y1, z1, x1, y1, z1, x1, y0, z0, PIPE, 0, ny, nz, u, v, -1);
        }
        cap(b, x0, y, false, u, v);
        cap(b, x1, y, true, u, v);
    }

    private static void cap(Build b, float x, float y, boolean positive, float u, float v) {
        int sides = 12;
        float nx = positive ? 1F : -1F;
        for (int i = 0; i < sides; i++) {
            float a0 = (float) (Math.PI * 2 * i / sides);
            float a1 = (float) (Math.PI * 2 * (i + 1) / sides);
            float y0 = y + (float) Math.cos(a0) * PIPE_R, z0 = Z + (float) Math.sin(a0) * PIPE_R;
            float y1 = y + (float) Math.cos(a1) * PIPE_R, z1 = Z + (float) Math.sin(a1) * PIPE_R;
            if (positive) b.solid(x, y, Z, x, y0, z0, x, y1, z1, x, y, Z, PIPE, nx, 0, 0, u, v, -1);
            else b.solid(x, y, Z, x, y1, z1, x, y0, z0, x, y, Z, PIPE, nx, 0, 0, u, v, -1);
        }
    }

    /**
     * Two panels on one pipe. {@code part} slides them apart along the track. {@code tie} pulls each one
     * back into a rope, and a swagged valance grows across the opening.
     */
    private static void curtain(Build b, TextureAtlasSprite wool, float x0, float x1, float[] rgb, float part, float tie, float drop, int joins) {
        float top = PIPE_Y - PIPE_R;
        float hem = top - drop;
        int span = Math.max(1, Math.round(x1 - x0));
        float half = span * 0.5F;
        float parted = CurtainBlock.partedStack(span, part);
        float budget = CurtainBlock.tiedBudget(span);
        panel(b, wool, x0, x1, top, hem, rgb, true, part, tie, half, parted, budget, 1F, 0F, 1F, (joins & 1) != 0);
        panel(b, wool, x0, x1, top, hem, rgb, false, part, tie, half, parted, budget, 1F, 0F, 1F, (joins & 2) != 0);
        if (part > 0.3F && tie < 0.25F) {
            panel(b, wool, x0, x1, top, hem, rgb, true, part, tie, half, parted, budget, 0.42F, -0.045F, 0.88F, false);
            panel(b, wool, x0, x1, top, hem, rgb, false, part, tie, half, parted, budget, 0.42F, -0.045F, 0.88F, false);
        }
        if (tie > 0.05F) swags(b, wool, x0, x1, top, hem, rgb, tie, budget, span);
        if (tie > 0.45F) {
            float show = clamp((tie - 0.45F) / 0.35F, 0F, 1F);
            float w = gatheredWidth(0.46F, budget);
            float y = top + (hem - top) * 0.46F;
            float len = Math.min(0.72F, drop * 0.22F) * show;
            dress(b, wool, x0 + w * 0.42F, y, Z - 0.03F, w * 0.55F, len);
            dress(b, wool, x1 - w * 0.42F, y, Z - 0.03F, w * 0.55F, len);
        }
    }

    /** One panel. {@code scale} keeps only the outer part, used for the pile of cloth at a jamb. */
    private static void panel(Build b, TextureAtlasSprite wool, float x0, float x1, float top, float hem, float[] rgb,
                              boolean left, float part, float tie, float half, float parted, float budget,
                              float scale, float zBias, float shadeMul, boolean joined) {
        int pleats = Mth.clamp(Math.round(half / 0.17F), 6, 24);
        int cols = pleats * 2;
        int rows = Mth.clamp((int) ((top - hem) / 0.2F), 14, 36);
        float[][] xs = new float[cols + 1][rows + 1];
        float[][] ys = new float[cols + 1][rows + 1];
        float[][] zs = new float[cols + 1][rows + 1];
        float[][] sa = new float[cols + 1][rows + 1];
        float[][] sb = new float[cols + 1][rows + 1];
        float[][] sc = new float[cols + 1][rows + 1];
        float[][] shade = new float[cols + 1][rows + 1];
        float seam = scale < 0.99F ? 0F : (1F - clamp(part * 5F + tie * 5F, 0F, 1F)) * 0.06F;
        float phase1 = left ? 0F : 1.7F;
        for (int c = 0; c <= cols; c++) {
            float u = c / (float) cols;
            for (int r = 0; r <= rows; r++) {
                float t = r / (float) rows;
                float gathered = gatheredWidth(t, budget);
                float straight = Mth.lerp(part, half, parted);
                float width = (Mth.lerp(tie, straight, gathered) + seam) * scale;
                float x = left ? x0 + width * u : x1 - width * u;
                float y = top + (hem - top) * t;
                float phase = u * pleats * (float) (Math.PI * 2);
                float wave = (float) Math.sin(phase) * 0.8F + (float) Math.sin(phase * 2.1F) * 0.2F;
                float amp = 0.062F + 0.025F * tie;
                float narrow = 1F - clamp(width / Math.max(0.2F, half), 0F, 1F);
                amp += 0.018F * narrow;
                float cinch = (float) Math.exp(-((t - 0.46F) / 0.055F) * ((t - 0.46F) / 0.055F));
                float z = Z + zBias + wave * amp * (0.3F + 0.7F * t);
                z -= cinch * 0.055F * tie;
                z -= u * u * 0.055F * (0.45F + 0.55F * (1F - tie));
                if (u < 0.06F) z += (0.06F - u) / 0.06F * 0.05F;
                // Wind: sin(0.065 t + 1.2 x + p1) * k1, and sin(0.11 t + p2) * k2.
                float k1 = 0.011F * t * (1F - cinch * tie);
                // An outer edge that meets a neighbouring run stays still, so the two never open a slit.
                if (joined) k1 *= clamp(u / 0.15F, 0F, 1F);
                float a = x * 1.2F + phase1;
                float swayA = k1 * (float) Math.cos(a);
                float swayB = k1 * (float) Math.sin(a);
                float swayC = 0.018F * t * u * part;
                if (r == 0) {
                    y = top;
                    z = Z + zBias + wave * 0.008F;
                    swayA = swayB = swayC = 0;
                }
                float ridge = 0.5F + 0.5F * (float) Math.cos(phase);
                float tone = (0.5F + 0.5F * ridge) * (0.92F + 0.08F * (1F - t));
                if (t > 0.94F) tone *= 0.78F;
                if (u > 0.92F) tone *= 0.86F;
                if (joined && c == 0) {
                    x += left ? -JOIN_LAP : JOIN_LAP;
                    z += left ? JOIN_DZ : -JOIN_DZ;
                }
                xs[c][r] = x;
                ys[c][r] = y;
                zs[c][r] = z;
                sa[c][r] = swayA;
                sb[c][r] = swayB;
                sc[c][r] = swayC;
                shade[c][r] = tone * shadeMul;
            }
        }
        b.sheet(wool, xs, ys, zs, sa, sb, sc, shade, rgb, 0.065F, 0.11F, left ? 0.4F : 2.1F);
    }

    /** Width of a tied panel, wide at the pipe, cinched at the rope, then a tail. */
    private static float gatheredWidth(float t, float budget) {
        float cinch = budget * 0.30F;
        float tail = budget * 0.78F;
        float tieT = 0.46F;
        if (t < tieT) {
            float k = t / tieT;
            float e = k * k * (3F - 2F * k);
            return budget + (cinch - budget) * e;
        }
        float k = (t - tieT) / (1F - tieT);
        float e = (float) Math.sin(k * Math.PI * 0.5);
        return cinch + (tail - cinch) * e;
    }

    private static void swags(Build b, TextureAtlasSprite wool, float x0, float x1, float top, float hem, float[] rgb,
                              float tie, float budget, int span) {
        int n = Mth.clamp(Math.round(span / 2.2F), 2, 6);
        float dip = Math.min(1.15F, Math.max(0.38F, (top - hem) * 0.22F)) * clamp(tie, 0F, 1F);
        float inset = budget * 0.2F;
        float a0 = x0 + inset;
        float a1 = x1 - inset;
        if (a1 - a0 < 0.4F) {
            a0 = x0;
            a1 = x1;
        }
        float width = a1 - a0;
        int cols = 12;
        int rows = 7;
        for (int i = 0; i < n; i++) {
            float xa = a0 + width * i / n;
            float xb = a0 + width * (i + 1) / n;
            float[][] xs = new float[cols + 1][rows + 1];
            float[][] ys = new float[cols + 1][rows + 1];
            float[][] zs = new float[cols + 1][rows + 1];
            float[][] sa = new float[cols + 1][rows + 1];
            float[][] sb = new float[cols + 1][rows + 1];
            float[][] shade = new float[cols + 1][rows + 1];
            for (int c = 0; c <= cols; c++) {
                float u = c / (float) cols;
                float scallop = (float) Math.sin(Math.PI * u);
                float yHem = top - 0.02F - dip * (float) Math.pow(scallop, 0.85);
                float x = xa + (xb - xa) * u;
                float sx = (float) Math.sin(x), cxs = (float) Math.cos(x);
                for (int r = 0; r <= rows; r++) {
                    float t = r / (float) rows;
                    float phase = u * (float) (Math.PI * 5);
                    float pleat = (float) Math.sin(phase);
                    xs[c][r] = x;
                    ys[c][r] = top + (yHem - top) * t;
                    zs[c][r] = Z - 0.04F * t + pleat * 0.022F * t;
                    // sin(0.05 t + x) * 0.006 t
                    sa[c][r] = 0.006F * t * cxs;
                    sb[c][r] = 0.006F * t * sx;
                    if (r == 0) {
                        zs[c][r] = Z - 0.01F;
                        sa[c][r] = sb[c][r] = 0;
                    }
                    float ridge = 0.5F + 0.5F * (float) Math.cos(phase);
                    shade[c][r] = 0.58F + 0.42F * ridge;
                }
            }
            b.sheet(wool, xs, ys, zs, sa, sb, null, shade, rgb, 0.05F, 0, 0);
        }
    }

    /** A gold rope around the bunch, and two tassels on the front of the knot. */
    private static void dress(Build b, TextureAtlasSprite wool, float x, float y, float z, float rx, float len) {
        float u = (wool.getU0() + wool.getU1()) * 0.5F;
        float v = (wool.getV0() + wool.getV1()) * 0.5F;
        int cell = b.cell(x, y);
        float rz = Math.max(0.045F, rx * 0.55F);
        loop(b, x, y, z, rx, rz, GOLD, u, v, cell);
        loop(b, x, y - 0.028F, z, rx * 0.92F, rz * 0.92F, GOLD_DIM, u, v, cell);
        float knotZ = z - rz - 0.012F;
        box(b, x - 0.025F, y - 0.05F, knotZ - 0.02F, x + 0.025F, y + 0.01F, knotZ + 0.012F, GOLD, u, v, cell);
        if (len < 0.2F) return;
        tassel(b, x - 0.018F, y - 0.05F, knotZ, len, u, v, cell);
        tassel(b, x + 0.018F, y - 0.05F, knotZ, len * 0.92F, u, v, cell);
    }

    private static void loop(Build b, float cx, float cy, float cz, float rx, float rz, int color, float u, float v, int cell) {
        int n = 14;
        float rope = 0.012F;
        for (int i = 0; i < n; i++) {
            float a0 = (float) (Math.PI * 2 * i / n);
            float a1 = (float) (Math.PI * 2 * (i + 1) / n);
            float x0 = cx + (float) Math.cos(a0) * rx;
            float z0 = cz + (float) Math.sin(a0) * rz;
            float x1 = cx + (float) Math.cos(a1) * rx;
            float z1 = cz + (float) Math.sin(a1) * rz;
            float nx = (float) Math.cos((a0 + a1) * 0.5);
            float nz = (float) Math.sin((a0 + a1) * 0.5);
            b.solid(x0, cy - rope, z0, x1, cy - rope, z1, x1, cy + rope, z1, x0, cy + rope, z0, color, nx, 0, nz, u, v, cell);
        }
    }

    private static void tassel(Build b, float x, float y, float z, float len, float u, float v, int cell) {
        float cord = Math.min(0.16F, len * 0.28F);
        cylinderY(b, x, y - cord, y, z, 0.008F, GOLD_DIM, u, v, cell);
        float bulb0 = y - cord - 0.07F;
        cylinderY(b, x, bulb0, y - cord, z, 0.022F, GOLD, u, v, cell);
        skirt(b, x, bulb0 - Math.max(0.08F, len - cord - 0.07F), bulb0, z, 0.055F, 0.02F, u, v, cell);
    }

    private static void skirt(Build b, float x, float y0, float y1, float z, float r0, float r1, float u, float v, int cell) {
        int sides = 7;
        for (int i = 0; i < sides; i++) {
            float a0 = (float) (Math.PI * 2 * i / sides);
            float a1 = (float) (Math.PI * 2 * (i + 1) / sides);
            float c0 = (float) Math.cos(a0), s0 = (float) Math.sin(a0);
            float c1 = (float) Math.cos(a1), s1 = (float) Math.sin(a1);
            b.solid(x + c0 * r1, y1, z + s0 * r1,
                    x + c1 * r1, y1, z + s1 * r1,
                    x + c1 * r0, y0, z + s1 * r0,
                    x + c0 * r0, y0, z + s0 * r0,
                    GOLD_DEEP, (c0 + c1) * 0.5F, 0, (s0 + s1) * 0.5F, u, v, cell);
        }
    }

    private static void cylinderY(Build b, float x, float y0, float y1, float z, float r, int color, float u, float v, int cell) {
        int sides = 8;
        for (int i = 0; i < sides; i++) {
            float a0 = (float) (Math.PI * 2 * i / sides);
            float a1 = (float) (Math.PI * 2 * (i + 1) / sides);
            float c0 = (float) Math.cos(a0), s0 = (float) Math.sin(a0);
            float c1 = (float) Math.cos(a1), s1 = (float) Math.sin(a1);
            b.solid(x + c0 * r, y0, z + s0 * r,
                    x + c1 * r, y0, z + s1 * r,
                    x + c1 * r, y1, z + s1 * r,
                    x + c0 * r, y1, z + s0 * r,
                    color, (c0 + c1) * 0.5F, 0, (s0 + s1) * 0.5F, u, v, cell);
        }
    }

    private static void box(Build b, float x0, float y0, float z0, float x1, float y1, float z1, int color, float u, float v, int cell) {
        b.solid(x0, y0, z1, x1, y0, z1, x1, y1, z1, x0, y1, z1, color, 0, 0, -1, u, v, cell);
        b.solid(x1, y0, z0, x0, y0, z0, x0, y1, z0, x1, y1, z0, color, 0, 0, 1, u, v, cell);
        b.solid(x0, y0, z0, x0, y0, z1, x0, y1, z1, x0, y1, z0, color, -1, 0, 0, u, v, cell);
        b.solid(x1, y0, z1, x1, y0, z0, x1, y1, z0, x1, y1, z1, color, 1, 0, 0, u, v, cell);
        b.solid(x0, y1, z1, x1, y1, z1, x1, y1, z0, x0, y1, z0, color, 0, 1, 0, u, v, cell);
        b.solid(x0, y0, z0, x1, y0, z0, x1, y0, z1, x0, y0, z1, color, 0, -1, 0, u, v, cell);
    }

    // ------------------------------------------------------------------------------------------------------------
    // Drawing

    private static void emit(VertexConsumer vc, PoseStack.Pose pose, Mesh mesh, double time, int frameLight) {
        Matrix4f m = pose.pose();
        Matrix3f nm = pose.normal();
        float m00 = m.m00(), m01 = m.m01(), m02 = m.m02();
        float m10 = m.m10(), m11 = m.m11(), m12 = m.m12();
        float m20 = m.m20(), m21 = m.m21(), m22 = m.m22();
        float m30 = m.m30(), m31 = m.m31(), m32 = m.m32();
        float n00 = nm.m00(), n01 = nm.m01(), n02 = nm.m02();
        float n10 = nm.m10(), n11 = nm.m11(), n12 = nm.m12();
        float n20 = nm.m20(), n21 = nm.m21(), n22 = nm.m22();
        int overlay = OverlayTexture.NO_OVERLAY;
        int[] cellLight = mesh.cellLight;

        // Distance to the middle of the run picks how many rows to skip. Pleats run across, so columns stay.
        float ccx = m00 * mesh.cx + m10 * mesh.cy + m20 * Z + m30;
        float ccy = m01 * mesh.cx + m11 * mesh.cy + m21 * Z + m31;
        float ccz = m02 * mesh.cx + m12 * mesh.cy + m22 * Z + m32;
        float dist = Mth.sqrt(ccx * ccx + ccy * ccy + ccz * ccz) - mesh.size * 0.5F;
        int stride = dist < 24F ? 1 : dist < 56F ? 2 : 4;
        // The back of the cloth, in view space.
        float bx = -BACK * m20, by = -BACK * m21, bz = -BACK * m22;

        for (Sheet s : mesh.sheets) {
            int rows = s.rows;
            int stride1 = rows + 1;
            int n = (s.cols + 1) * stride1;
            if (vx.length < n) {
                vx = new float[n];
                vy = new float[n];
                vz = new float[n];
                lz = new float[n];
            }
            float s1 = (float) Math.sin(s.w1 * time);
            float c1 = (float) Math.cos(s.w1 * time);
            float s2 = s.w2 == 0 ? 0 : (float) Math.sin(s.w2 * time + s.ph2);
            float[] xs = s.x, ys = s.y, z0 = s.z0, sa = s.sa, sb = s.sb, sc = s.sc;
            for (int i = 0; i < n; i++) {
                float x = xs[i], y = ys[i];
                float z = z0[i] + sa[i] * s1 + sb[i] * c1 + sc[i] * s2;
                lz[i] = z;
                vx[i] = m00 * x + m10 * y + m20 * z + m30;
                vy[i] = m01 * x + m11 * y + m21 * z + m31;
                vz[i] = m02 * x + m12 * y + m22 * z + m32;
            }
            // Rows to draw: every stride-th, always ending on the hem.
            if (rowList.length < rows + 2) rowList = new int[rows + 2];
            int nr = 0;
            for (int r = 0; r < rows; r += stride) rowList[nr++] = r;
            rowList[nr++] = rows;

            float[] us = s.u, vs = s.v, rs = s.r, gs = s.g, bs = s.b;
            int[] quadCell = s.quadCell;
            for (int c = 0; c < s.cols; c++) {
                int col0 = c * stride1;
                int col1 = col0 + stride1;
                for (int k = 0; k + 1 < nr; k++) {
                    int r = rowList[k];
                    int r2 = rowList[k + 1];
                    int i0 = col0 + r, i1 = col1 + r, i2 = col1 + r2, i3 = col0 + r2;
                    // Normal from the first three corners, as the cloth was always lit.
                    float ax = xs[i1] - xs[i0], ay = ys[i1] - ys[i0], az = lz[i1] - lz[i0];
                    float cx = xs[i2] - xs[i0], cy = ys[i2] - ys[i0], cz = lz[i2] - lz[i0];
                    float nx = ay * cz - az * cy;
                    float ny = az * cx - ax * cz;
                    float nz = ax * cy - ay * cx;
                    float len = nx * nx + ny * ny + nz * nz;
                    if (len < 1e-12F) continue;
                    float inv = 1F / (float) Math.sqrt(len);
                    nx *= inv; ny *= inv; nz *= inv;
                    float wx = n00 * nx + n10 * ny + n20 * nz;
                    float wy = n01 * nx + n11 * ny + n21 * nz;
                    float wz = n02 * nx + n12 * ny + n22 * nz;
                    int light = cellLight[quadCell[c * rows + r]];
                    // Both faces sit 1.2 cm apart; only the one turned toward the camera can be seen.
                    if (wx * vx[i0] + wy * vy[i0] + wz * vz[i0] <= 0) {
                        vc.vertex(vx[i0], vy[i0], vz[i0], rs[i0], gs[i0], bs[i0], 1F, us[i0], vs[i0], overlay, light, wx, wy, wz);
                        vc.vertex(vx[i1], vy[i1], vz[i1], rs[i1], gs[i1], bs[i1], 1F, us[i1], vs[i1], overlay, light, wx, wy, wz);
                        vc.vertex(vx[i2], vy[i2], vz[i2], rs[i2], gs[i2], bs[i2], 1F, us[i2], vs[i2], overlay, light, wx, wy, wz);
                        vc.vertex(vx[i3], vy[i3], vz[i3], rs[i3], gs[i3], bs[i3], 1F, us[i3], vs[i3], overlay, light, wx, wy, wz);
                    } else {
                        vc.vertex(vx[i0] + bx, vy[i0] + by, vz[i0] + bz, rs[i0], gs[i0], bs[i0], 1F, us[i0], vs[i0], overlay, light, -wx, -wy, -wz);
                        vc.vertex(vx[i3] + bx, vy[i3] + by, vz[i3] + bz, rs[i3], gs[i3], bs[i3], 1F, us[i3], vs[i3], overlay, light, -wx, -wy, -wz);
                        vc.vertex(vx[i2] + bx, vy[i2] + by, vz[i2] + bz, rs[i2], gs[i2], bs[i2], 1F, us[i2], vs[i2], overlay, light, -wx, -wy, -wz);
                        vc.vertex(vx[i1] + bx, vy[i1] + by, vz[i1] + bz, rs[i1], gs[i1], bs[i1], 1F, us[i1], vs[i1], overlay, light, -wx, -wy, -wz);
                    }
                }
            }
        }

        float[] q = mesh.solids;
        for (int i = 0; i < mesh.solidCount; i++) {
            int o = i * 20;
            int cell = mesh.solidCells[i];
            int light = cell < 0 ? frameLight : cellLight[cell];
            float nx = q[o + 12], ny = q[o + 13], nz = q[o + 14];
            float wx = n00 * nx + n10 * ny + n20 * nz;
            float wy = n01 * nx + n11 * ny + n21 * nz;
            float wz = n02 * nx + n12 * ny + n22 * nz;
            float r = q[o + 15], g = q[o + 16], b = q[o + 17], u = q[o + 18], v = q[o + 19];
            for (int k = 0; k < 4; k++) {
                float x = q[o + k * 3], y = q[o + k * 3 + 1], z = q[o + k * 3 + 2];
                vc.vertex(m00 * x + m10 * y + m20 * z + m30, m01 * x + m11 * y + m21 * z + m31, m02 * x + m12 * y + m22 * z + m32,
                        r, g, b, 1F, u, v, overlay, light, wx, wy, wz);
            }
        }
    }

    /** Wind scale near a joined end: none at the edge, full 0.3 blocks in. */
    private static float joinCalm(float fromLeft, float fromRight, int joins) {
        float k = 1F;
        if ((joins & 1) != 0) k = Math.min(k, clamp(fromLeft / 0.3F, 0F, 1F));
        if ((joins & 2) != 0) k = Math.min(k, clamp(fromRight / 0.3F, 0F, 1F));
        return k;
    }

    private static float overlap(int c, int cols, int joins) {
        if (c == 0 && (joins & 1) != 0) return -JOIN_LAP;
        if (c == cols && (joins & 2) != 0) return JOIN_LAP;
        return 0F;
    }

    private static float overlapZ(int c, int cols, int joins) {
        if (c == 0 && (joins & 1) != 0) return JOIN_DZ;
        if (c == cols && (joins & 2) != 0) return -JOIN_DZ;
        return 0F;
    }

    private static int color(float[] rgb, float shade) {
        int r = clamp255(rgb[0] * shade);
        int g = clamp255(rgb[1] * shade);
        int b = clamp255(rgb[2] * shade);
        return (r << 16) | (g << 8) | b;
    }

    private static int clamp255(float v) {
        return Math.max(0, Math.min(255, (int) (v * 255F)));
    }

    private static float clamp(float v, float lo, float hi) {
        return Math.max(lo, Math.min(hi, v));
    }
}

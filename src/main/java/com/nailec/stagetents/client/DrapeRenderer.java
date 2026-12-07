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
import java.util.Iterator;
import java.util.List;
import java.util.Map;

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
    private static final Map<Long, Mesh> MESHES = new java.util.LinkedHashMap<>(64, 0.75F, true);
    private static final long CACHE_BYTES = 32L * 1024 * 1024;
    private static long cacheBytes;
    private static long lastSweep;

    /** Which run was already drawn this frame. The foot is submitted twice (chunk pass and off-screen pass). */
    private static final it.unimi.dsi.fastutil.longs.LongSet drawn = new it.unimi.dsi.fastutil.longs.LongOpenHashSet();

    static void beginFrame() {
        drawn.clear();
    }

    /** View-space scratch for one sheet. Rendering is single threaded. */
    private static float[] vx = new float[0], vy = new float[0], vz = new float[0], lz = new float[0];
    private static int[] rowList = new int[0];

    // Construction scratch is copied into each sheet. No world references; render-thread access only.
    private static final Map<Integer, Grid> GRIDS = new java.util.LinkedHashMap<>(8, 0.75F, true);
    private static long gridBytes;
    private static final long GRID_BUDGET = 4L * 1024 * 1024;
    private static final class Grid {
        final float[][] x,y,z,a,b,c,shade;
        final long bytes;
        Grid(int cols,int rows) {
            x=new float[cols+1][rows+1]; y=new float[cols+1][rows+1]; z=new float[cols+1][rows+1];
            a=new float[cols+1][rows+1]; b=new float[cols+1][rows+1]; c=new float[cols+1][rows+1];
            shade=new float[cols+1][rows+1]; bytes=(long)(cols+1)*(rows+1)*7*4;
        }
    }
    private static Grid grid(int cols,int rows) {
        int key=(cols<<16)|rows;
        Grid grid=GRIDS.get(key);
        if (grid!=null) return grid;
        grid=new Grid(cols,rows);
        if (grid.bytes<=GRID_BUDGET) {
            GRIDS.put(key,grid); gridBytes+=grid.bytes;
            var it=GRIDS.values().iterator();
            while (GRIDS.size()>8 || gridBytes>GRID_BUDGET) { gridBytes-=it.next().bytes; it.remove(); }
        }
        return grid;
    }
    public DrapeRenderer(BlockEntityRendererProvider.Context ctx) {}

    static long cacheBytes() { return cacheBytes; }
    static long workspaceBytes() { return gridBytes + (long) vx.length * 16 + (long) rowList.length * 4; }

    static void clearCache() {
        MESHES.clear();
        cacheBytes = 0;
        drawn.clear();
        lastSweep = 0;
        vx = vy = vz = lz = new float[0];
        rowList = new int[0];
        GRIDS.clear();
        gridBytes = 0;
    }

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
        long start = RenderDiagnostics.start();
        try {
            renderContents(be, partialTick, ps, buffers, light, overlay);
        } finally {
            RenderDiagnostics.elapsed(RenderDiagnostics.DRAPE_TOTAL_NS, start);
        }
    }

    private void renderContents(DrapeBlockEntity be, float partialTick, PoseStack ps, MultiBufferSource buffers, int light, int overlay) {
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
        double id = gameTime + (double) partialTick;
        long key = run.get(0).asLong();
        if (!drawn.add(key)) return;
        sweep(gameTime);
        RenderDiagnostics.add(RenderDiagnostics.DRAPE_RUNS, 1);

        DrapeBlockEntity src = level.getBlockEntity(run.get(0)) instanceof DrapeBlockEntity first ? first : be;
        if (!frise) state = src.getBlockState();
        int settings = (be.joins() << 16) | (curtain ? (src.drop() << 8) | (src.open() << 4) | src.mode().ordinal() : 0);
        // Keep the off-screen anchor path: the entire run, not its foot, determines visibility.
        if (!RenderCulling.visible(ps.last(), src.getRenderBoundingBox(), be.getBlockPos())) {
            RenderDiagnostics.add(RenderDiagnostics.DRAPE_CULLED, 1);
            return;
        }
        Mesh mesh = mesh(level, key, run, state, settings, gameTime);

        VertexConsumer vc = buffers.getBuffer(RenderType.entityCutoutNoCull(InventoryMenu.BLOCK_ATLAS));
        Direction facing = state.getValue(FurnitureBlock.FACING);
        ps.pushPose();
        ps.translate(0.5, 0, 0.5);
        ps.mulPose(Axis.YP.rotationDegrees(-facing.toYRot() + 180));
        ps.translate(-0.5, 0, -0.5);
        // Model +X runs toward the right-hand neighbour; the mesh starts at the first block of the run.
        ps.translate(-index, 0, 0);
        long drawStart = RenderDiagnostics.start();
        emit(vc, ps.last(), mesh, id, light);
        RenderDiagnostics.elapsed(RenderDiagnostics.DRAPE_DRAW_NS, drawStart);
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

    private static Mesh mesh(Level level, long key, List<BlockPos> run, BlockState state, int settings, long gameTime) {
        BlockState shape = shapeKey(state);
        Mesh m = MESHES.get(key);
        if (m == null || m.level != level || m.size != run.size() || m.state != shape || m.settings != settings) {
            long buildStart = RenderDiagnostics.start();
            RenderDiagnostics.add(RenderDiagnostics.DRAPE_REBUILDS, 1);
            m = build(level, run.get(0), run.size(), state, settings);
            RenderDiagnostics.elapsed(RenderDiagnostics.DRAPE_BUILD_NS, buildStart);
            m.state = shape;
            m.settings = settings;
            Mesh previous = MESHES.remove(key);
            if (previous != null) cacheBytes -= previous.cpuBytes;
            if (m.cpuBytes <= CACHE_BYTES) {
                MESHES.put(key, m);
                cacheBytes += m.cpuBytes;
            }
            var oldest = MESHES.values().iterator();
            while (cacheBytes > CACHE_BYTES && oldest.hasNext()) {
                cacheBytes -= oldest.next().cpuBytes;
                oldest.remove();
            }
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
            Mesh mesh = it.next();
            if (Math.abs(gameTime - mesh.lastUsed) > 200) {
                cacheBytes -= mesh.cpuBytes;
                it.remove();
            }
        }
    }

    private static void relight(Mesh m) {
        RenderDiagnostics.add(RenderDiagnostics.DRAPE_RELIGHTS, 1);
        for (int i = 0; i < m.cellPos.length; i++) {
            m.cellLight[i] = LevelRenderer.getLightColor(m.level, BlockPos.of(m.cellPos[i]));
        }
    }

    // Mesh data

    /** A cached run: cloth sheets on a grid, flat-coloured solids, and the block cells their light comes from. */
    private static final class Mesh {
        Level level;
        int size;
        BlockState state;
        int settings;
        final List<Sheet> sheets = new ArrayList<>();
        float[] solids;
        int[] solidCells;
        int solidCount;
        long[] cellPos;
        int[] cellLight;
        long lightTick;
        long lastUsed;
        float cx, cy;
        long cpuBytes;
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
            m.cpuBytes = (long) m.solids.length * 4 + (long) m.solidCells.length * 4
                    + (long) m.cellPos.length * 8 + (long) m.cellLight.length * 4;
            for (Sheet sheet : m.sheets) {
                m.cpuBytes += (long) sheet.x.length * 11 * 4 + (long) sheet.quadCell.length * 4;
            }
            m.cx = size * 0.5F;
            return m;
        }
    }

    // ------------------------------------------------------------------------------------------------------------
    // Building (same cloth as before, now in run-start coordinates: x runs 0 to size)

    private static Mesh build(Level level, BlockPos start, int size, BlockState state, int settings) {
        Direction facing = state.getValue(FurnitureBlock.FACING);
        boolean frise = state.getBlock() instanceof FriseBlock;
        boolean curtain = state.getBlock() instanceof CurtainBlock;
        DyeColor dye = state.getValue(FurnitureBlock.COLOR);
        float[] rgb = dye.getTextureDiffuseColors();
        var atlas = Minecraft.getInstance().getModelManager().getAtlas(InventoryMenu.BLOCK_ATLAS);
        TextureAtlasSprite wool = atlas.getSprite(WOOL);
        TextureAtlasSprite iron = atlas.getSprite(IRON);

        int joins = settings >> 16;
        Build b = new Build(level, start, facing);
        float x0 = 0;
        float x1 = size;
        float pipeY = curtain || frise ? PIPE_Y : state.getValue(PendrillonBlock.HEIGHT) - 0.06F;
        float hem;
        if (curtain) {
            float drop = CurtainBlock.length((settings >> 8) & 0xFF);
            hem = PIPE_Y - PIPE_R - drop;
            CurtainBlock.Mode mode = CurtainBlock.Mode.values()[settings & 0xF];
            curtain(b, wool, size, rgb, mode, (settings >> 4) & 0xF, drop);
            staticRail(b, iron, size, pipeY);
        } else if (frise) {
            float drop = FriseBlock.length(state.getValue(FriseBlock.DROP));
            hem = pipeY - PIPE_R - drop;
            cloth(b, wool, x0, x1, pipeY - PIPE_R, hem, 0.14F, true, rgb, true, joins);
        } else {
            hem = 0.02F;
            pendrillon(b, wool, iron, size, pipeY, rgb);
        }
        if (frise) pipe(b, iron, x0 - 0.04F, x1 + 0.04F, pipeY);
        Mesh m = b.finish(size);
        m.cy = (pipeY + hem) * 0.5F;
        return m;
    }

    private static void pendrillon(Build b, TextureAtlasSprite wool, TextureAtlasSprite iron,
                                   int span, float pipeY, float[] rgb) {
        box(b, wool, 0, span, 0.02F, pipeY - PIPE_R, Z, 0.02F, color(rgb, 0.85F));
        staticRail(b, iron, span, pipeY);
    }

    private static void staticRail(Build b, TextureAtlasSprite iron, int span, float pipeY) {
        box(b, iron, -0.04F, span + 0.04F, pipeY - PIPE_R, pipeY + PIPE_R, Z, PIPE_R, PIPE);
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
        Grid grid=grid(cols,rows);
        float[][] xs=grid.x, ys=grid.y, zs=grid.z, sa=grid.a, sb=grid.b, sc=grid.c, shade=grid.shade;
        float windAmp = border ? 0.008F : 0.015F;
        for (int c = 0; c <= cols; c++) {
            float u = c / (float) cols;
            float x = x0 + (x1 - x0) * u;
            float pleat = (float) Math.sin(x * (Math.PI * 2 / 0.2));
            float gather = (float) Math.sin(x * (Math.PI * 2 / 0.1));
            float windSin = (float) Math.sin(x * 1.3F);
            float windCos = (float) Math.cos(x * 1.3F);
            float ridge = 0.5F + 0.5F * (float) Math.cos(x * (Math.PI * 2 / 0.2));
            float scallopWave = scallop ? (float) Math.sin(x * (Math.PI * 2 / 0.5)) : 0;
            for (int r = 0; r <= rows; r++) {
                float t = r / (float) rows;
                float y = top + (hem - top) * t;
                float fromPipe = top - y;
                float inHead = head <= 0 ? 0 : clamp(1F - fromPipe / head, 0, 1);
                float open = clamp((fromPipe - head * 0.35F) / Math.max(0.2F, top - hem), 0, 1);
                float z = Z + pleat * (0.015F + 0.07F * open) + gather * 0.04F * inHead * (1F - inHead) * 4F;
                // sin(w t + 1.3 x) = sin(w t) cos(1.3 x) + cos(w t) sin(1.3 x)
                float k = windAmp * open * joinCalm(x - x0, x1 - x, joins);
                if (scallop) y += scallopWave * 0.055F * open * open;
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

    /** The cloth is static and its quad count is independent of the number of blocks in the run. */
    private static void curtain(Build b, TextureAtlasSprite wool, int span, float[] rgb,
                                CurtainBlock.Mode mode, int open, float drop) {
        float top = PIPE_Y - PIPE_R;
        float hem = top - drop;
        float left = 0;
        float right = span;
        int cloth = color(rgb, 0.85F);
        if (mode == CurtainBlock.Mode.CLOSED) {
            box(b, wool, left, right, hem, top, Z, 0.02F, cloth);
        } else if (mode == CurtainBlock.Mode.PARTED) {
            float width = CurtainBlock.partedStack(span, open / (float) CurtainBlock.MAX_OPEN);
            if (width * 2 >= span) {
                box(b, wool, left, right, hem, top, Z, 0.02F, cloth);
            } else {
                box(b, wool, left, width, hem, top, Z, 0.02F, cloth);
                box(b, wool, span - width, right, hem, top, Z, 0.02F, cloth);
            }
        } else {
            float width = CurtainBlock.tiedBudget(span);
            float knotY = top - drop * 0.46F;
            tiedPanel(b, wool, left, width, top, knotY, hem, cloth);
            tiedPanel(b, wool, right, -width, top, knotY, hem, cloth);
        }
    }

    private static void tiedPanel(Build b, TextureAtlasSprite wool, float edge, float width,
                                  float top, float knotY, float hem, int color) {
        float neck = edge + width * 0.30F;
        float tail = edge + width * 0.78F;
        float u = (wool.getU0() + wool.getU1()) * 0.5F;
        float v = (wool.getV0() + wool.getV1()) * 0.5F;
        float front = Z - 0.02F;
        float back = Z + 0.02F;
        b.solid(edge, top, front, edge + width, top, front, neck, knotY, front, edge, knotY, front, color, 0, 0, -1, u, v, -1);
        b.solid(edge, knotY, front, neck, knotY, front, tail, hem, front, edge, hem, front, color, 0, 0, -1, u, v, -1);
        b.solid(edge, top, back, edge, knotY, back, neck, knotY, back, edge + width, top, back, color, 0, 0, 1, u, v, -1);
        b.solid(edge, knotY, back, edge, hem, back, tail, hem, back, neck, knotY, back, color, 0, 0, 1, u, v, -1);
        box(b, wool, Math.min(edge, neck), Math.max(edge, neck), knotY - 0.025F, knotY + 0.025F, Z, 0.025F, GOLD);
    }

    private static void box(Build b, TextureAtlasSprite sprite, float x0, float x1, float y0, float y1,
                            float centerZ, float depth, int color) {
        float z0 = centerZ - depth, z1 = centerZ + depth;
        float u = (sprite.getU0() + sprite.getU1()) * 0.5F;
        float v = (sprite.getV0() + sprite.getV1()) * 0.5F;
        b.solid(x0,y0,z0, x0,y1,z0, x1,y1,z0, x1,y0,z0, color, 0,0,-1, u,v,-1);
        b.solid(x0,y0,z1, x1,y0,z1, x1,y1,z1, x0,y1,z1, color, 0,0,1, u,v,-1);
        b.solid(x0,y0,z0, x0,y0,z1, x0,y1,z1, x0,y1,z0, color, -1,0,0, u,v,-1);
        b.solid(x1,y0,z0, x1,y1,z0, x1,y1,z1, x1,y0,z1, color, 1,0,0, u,v,-1);
        b.solid(x0,y0,z0, x1,y0,z0, x1,y0,z1, x0,y0,z1, color, 0,-1,0, u,v,-1);
        b.solid(x0,y1,z0, x0,y1,z1, x1,y1,z1, x1,y1,z0, color, 0,1,0, u,v,-1);
    }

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
            // Select before deformation: unreferenced rows must do no per-frame work.
            if (rowList.length < rows + 2) rowList = new int[rows + 2];
            int nr = 0;
            for (int r = 0; r < rows; r += stride) rowList[nr++] = r;
            rowList[nr++] = rows;
            RenderDiagnostics.add(RenderDiagnostics.DRAPE_EVALUATED, (long) (s.cols + 1) * nr);
            for (int c = 0; c <= s.cols; c++) {
                for (int k = 0; k < nr; k++) {
                    int i = c * stride1 + rowList[k];
                    float x = xs[i], y = ys[i];
                    float z = z0[i] + sa[i] * s1 + sb[i] * c1 + sc[i] * s2;
                    lz[i] = z;
                    vx[i] = m00 * x + m10 * y + m20 * z + m30;
                    vy[i] = m01 * x + m11 * y + m21 * z + m31;
                    vz[i] = m02 * x + m12 * y + m22 * z + m32;
                }
            }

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
                    RenderDiagnostics.add(RenderDiagnostics.DRAPE_SUBMITTED, 4);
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

        RenderDiagnostics.add(RenderDiagnostics.DRAPE_SUBMITTED, (long) mesh.solidCount * 4);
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

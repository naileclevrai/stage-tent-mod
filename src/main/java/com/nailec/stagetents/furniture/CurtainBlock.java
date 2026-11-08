package com.nailec.stagetents.furniture;

import com.nailec.stagetents.client.ClientHooks;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.util.StringRepresentable;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.DyeColor;
import net.minecraft.world.item.DyeItem;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.EntityBlock;
import net.minecraft.world.level.block.RenderShape;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.ChunkAccess;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.shapes.CollisionContext;
import net.minecraft.world.phys.shapes.Shapes;
import net.minecraft.world.phys.shapes.VoxelShape;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.fml.DistExecutor;

import javax.annotation.Nullable;
import java.util.List;

/**
 * A theatre curtain hung from a pipe. Place the blocks in a line at pipe height. The whole run is one cloth:
 * closed, tied back with ropes, or parted along the track. Dye recolours the cloth. The ropes stay gold.
 */
public class CurtainBlock extends ConnectedFurnitureBlock implements EntityBlock {
    /** Each step is 25 cm. 16 is a 4 m curtain, 48 is 12 m. */
    public static final int MIN_DROP = 4;
    public static final int MAX_DROP = 48;
    public static final int MAX_OPEN = 8;

    public static final int DEFAULT_DROP = 16;
    public static final int DEFAULT_OPEN = 6;

    public CurtainBlock(Properties props) {
        super(props, Spec.of(true, DyeColor.RED, new double[]{0, 14, 6, 16, 16, 10}), "curtain");
    }

    public enum Mode implements StringRepresentable {
        CLOSED("closed"),
        TIED("tied"),
        PARTED("parted");

        private final String name;

        Mode(String name) {
            this.name = name;
        }

        @Override
        public String getSerializedName() {
            return name;
        }

        public static Mode byName(String name) {
            for (Mode m : values()) if (m.name.equals(name)) return m;
            return CLOSED;
        }
    }

    /** How far the hem hangs below the pipe, in blocks. */
    public static float length(int drop) {
        return net.minecraft.util.Mth.clamp(drop, MIN_DROP, MAX_DROP) * 0.25F;
    }

    public static String label(int drop) {
        int cm = Math.round(length(drop) * 100F);
        if (cm < 100) return cm + " cm";
        if (cm % 100 == 0) return (cm / 100) + " m";
        if (cm % 10 == 0) return (cm / 100) + "." + ((cm % 100) / 10) + " m";
        return (cm / 100) + "." + (cm % 100 < 10 ? "0" : "") + (cm % 100) + " m";
    }

    /** How many blocks of cloth stay piled at each jamb when the curtain is parted by {@code amount} (0 to 1). */
    public static float partedStack(int span, float amount) {
        float s = Math.max(1, span);
        float a = net.minecraft.util.Mth.clamp(amount, 0F, 1F);
        float floor = Math.min(0.42F, s * 0.22F);
        return Math.max(floor, s * 0.5F * (1F - 0.74F * a));
    }

    /** Widest part of a tied-back panel, at the pipe. */
    public static float tiedBudget(int span) {
        float s = Math.max(1, span);
        float wanted = s * 0.20F;
        float floor = Math.min(0.62F, s * 0.36F);
        return net.minecraft.util.Mth.clamp(wanted, floor, 1.25F);
    }

    @Override
    @SuppressWarnings("deprecation")
    public RenderShape getRenderShape(BlockState state) {
        return RenderShape.ENTITYBLOCK_ANIMATED;
    }

    @Override
    @SuppressWarnings("deprecation")
    public VoxelShape getShape(BlockState state, BlockGetter level, BlockPos pos, CollisionContext ctx) {
        VoxelShape body = getCollisionShape(state, level, pos, ctx);
        if (!body.isEmpty()) return body;
        return rotated(new double[]{0, 14, 6, 16, 16, 10}, state.getValue(FACING));
    }

    /**
     * The drop and the opening live on the block entity. Chunk getters are skipped: on a worker thread they could
     * promote a block entity, and the shape they need (light, occlusion) is the cached default anyway.
     */
    @Override
    @SuppressWarnings("deprecation")
    public VoxelShape getCollisionShape(BlockState state, BlockGetter level, BlockPos pos, CollisionContext ctx) {
        Direction facing = state.getValue(FACING);
        if (level instanceof ChunkAccess || !(level.getBlockEntity(pos) instanceof DrapeBlockEntity be)) {
            return closed(DEFAULT_DROP, facing);
        }
        int drop = be.drop();
        Mode mode = be.mode();
        if (mode == Mode.CLOSED || be.getLevel() == null) return closed(drop, facing);
        // Entities ask for this shape many times a tick; the block entity keeps it until the run or the settings change.
        int open = be.open();
        return be.shape(state, () -> openShape(mode, open, be.run(), be.runIndex(), facing, 0.94 - length(drop), 0.98));
    }

    /** A closed curtain is a full slice that only depends on drop and facing, so it is built once. */
    private static final VoxelShape[] CLOSED = new VoxelShape[(MAX_DROP + 1) * 4];

    private static VoxelShape closed(int drop, Direction facing) {
        drop = net.minecraft.util.Mth.clamp(drop, MIN_DROP, MAX_DROP);
        int i = drop * 4 + facing.get2DDataValue();
        VoxelShape s = CLOSED[i];
        if (s == null) CLOSED[i] = s = slice(facing, 0, 1, 0.94 - length(drop), 0.98);
        return s;
    }

    private static VoxelShape openShape(Mode mode, int open, List<BlockPos> run, int index, Direction facing, double y0, double y1) {
        if (index < 0 || run.isEmpty()) return slice(facing, 0, 1, y0, y1);
        float stack = mode == Mode.TIED
                ? tiedBudget(run.size())
                : partedStack(run.size(), open / (float) MAX_OPEN);
        return coverage(facing, index, run.size(), stack, y0, y1);
    }

    @Override
    @SuppressWarnings("deprecation")
    public VoxelShape getOcclusionShape(BlockState state, BlockGetter level, BlockPos pos) {
        return Shapes.empty();
    }

    /** Cloth of {@code stack} blocks at each end of a run, clipped to block {@code index}. */
    private static VoxelShape coverage(Direction facing, int index, int span, float stack, double y0, double y1) {
        float left1 = Math.min(1F, Math.max(0F, stack - index));
        float rightStart = span - stack;
        float right0 = 1F;
        float right1 = 0F;
        if (index + 1F > rightStart) {
            right0 = Math.max(0F, rightStart - index);
            right1 = 1F;
        }
        VoxelShape shape = Shapes.empty();
        if (left1 > 0.02F) shape = Shapes.or(shape, slice(facing, 0, left1, y0, y1));
        if (right1 - right0 > 0.02F && right0 < 0.98F) shape = Shapes.or(shape, slice(facing, right0, right1, y0, y1));
        return shape;
    }

    private static VoxelShape slice(Direction facing, float x0, float x1, double y0, double y1) {
        if (x1 - x0 < 0.02F) return Shapes.empty();
        return rotated(new double[]{x0 * 16F, y0 * 16F, 6, x1 * 16F, y1 * 16F, 10}, facing);
    }

    @Override
    public BlockEntity newBlockEntity(BlockPos pos, BlockState state) {
        return new DrapeBlockEntity(pos, state);
    }

    @Override
    @SuppressWarnings("deprecation")
    public InteractionResult use(BlockState state, Level level, BlockPos pos, Player player, InteractionHand hand, BlockHitResult hit) {
        ItemStack held = player.getItemInHand(hand);
        if (held.getItem() instanceof DyeItem dye) {
            if (!level.isClientSide && !Drapes.dye(level, pos, state, dye.getDyeColor())) return InteractionResult.PASS;
            return InteractionResult.sidedSuccess(level.isClientSide);
        }
        if (held.isEmpty()) {
            if (level.isClientSide) {
                DistExecutor.unsafeRunWhenOn(Dist.CLIENT, () -> () -> ClientHooks.openCurtainScreen(pos));
            }
            return InteractionResult.sidedSuccess(level.isClientSide);
        }
        return super.use(state, level, pos, player, hand, hit);
    }

    /** Menu: one setting for the whole run, so both panels stay matched. */
    public static void apply(Level level, BlockPos pos, BlockState state, int mode, int drop, int open) {
        int modeIndex = net.minecraft.util.Mth.clamp(mode, 0, Mode.values().length - 1);
        Mode next = Mode.values()[modeIndex];
        int d = net.minecraft.util.Mth.clamp(drop, MIN_DROP, MAX_DROP);
        int o = net.minecraft.util.Mth.clamp(open, 0, MAX_OPEN);
        for (BlockPos p : Drapes.run(level, pos, state)) {
            if (level.getBlockEntity(p) instanceof DrapeBlockEntity be) be.setCurtain(next, d, o);
        }
    }

    /** A block added to a run hangs like the rest of it, so the cloth does not jump when another block draws it. */
    @Override
    public void setPlacedBy(Level level, BlockPos pos, BlockState state, @Nullable LivingEntity placer, ItemStack stack) {
        super.setPlacedBy(level, pos, state, placer, stack);
        if (level.isClientSide || !(level.getBlockEntity(pos) instanceof DrapeBlockEntity mine)) return;
        Direction facing = state.getValue(FACING);
        for (Direction side : new Direction[]{facing.getCounterClockWise(), facing.getClockWise()}) {
            BlockPos n = pos.relative(side);
            BlockState other = level.getBlockState(n);
            if (other.getBlock() == this && other.getValue(FACING) == facing
                    && level.getBlockEntity(n) instanceof DrapeBlockEntity be) {
                mine.setCurtain(be.mode(), be.drop(), be.open());
                return;
            }
        }
    }
}

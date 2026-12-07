package com.nailec.stagetents.furniture;

import com.nailec.stagetents.client.ClientHooks;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.item.DyeColor;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.fml.DistExecutor;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;

/** A frise or a pendrillon run: neighbours of the same block, facing the same way. */
public final class Drapes {
    private Drapes() {}

    /**
     * Bumped whenever a drape block entity appears, goes away or changes state, on either side. A cached run is
     * reused only while this has not moved, so placing a curtain never leaves a neighbour with a stale run.
     */
    private static final AtomicInteger REVISION = new AtomicInteger();

    static void touch() {
        REVISION.incrementAndGet();
    }

    static int revision() {
        return REVISION.get();
    }

    /**
     * The run through {@code origin}, cached on its block entity. Rendering, culling and collision all ask for it,
     * every frame and every entity move, so a fresh scan each time made long runs cost n squared.
     */
    public static List<BlockPos> run(Level level, BlockPos origin, BlockState state) {
        if (level != null && level.getBlockEntity(origin) instanceof DrapeBlockEntity be && be.getBlockState() == state) {
            return be.run();
        }
        return scan(level, origin, state);
    }

    static List<BlockPos> scan(Level level, BlockPos origin, BlockState state) {
        Direction facing = state.getValue(FurnitureBlock.FACING);
        Direction left = facing.getCounterClockWise();
        Direction right = facing.getClockWise();
        Block block = state.getBlock();
        if (block instanceof CurtainBlock || block instanceof PendrillonBlock) {
            return scanStraightRun(origin, right, pos -> level.hasChunkAt(pos) && continues(level, pos, block, facing));
        }
        BlockPos start = origin;
        for (int i = 0; i < 48; i++) {
            BlockPos next = start.relative(left);
            if (!continues(level, next, block, facing)) break;
            start = next;
        }
        List<BlockPos> out = new ArrayList<>();
        BlockPos p = start;
        for (int i = 0; i < 64; i++) {
            out.add(p);
            BlockPos next = p.relative(right);
            if (!continues(level, next, block, facing)) break;
            p = next;
        }
        return List.copyOf(out);
    }

    static List<BlockPos> scanStraightRun(BlockPos origin, Direction right,
                                      java.util.function.Predicate<BlockPos> connected) {
        BlockPos start = origin;
        Direction left = right.getOpposite();
        while (connected.test(start.relative(left))) start = start.relative(left);
        List<BlockPos> positions = new ArrayList<>();
        BlockPos pos = start;
        do {
            positions.add(pos);
            pos = pos.relative(right);
        } while (connected.test(pos));
        return List.copyOf(positions);
    }

    /** How far up or down a neighbouring run still counts as joined: a full-length curtain hangs 12 blocks. */
    private static final int JOIN_RANGE = 16;

    /**
     * Bit 1: the column left of the run holds the same drape, facing the same way, at another height. Bit 2: the
     * same on the right. Those runs hang side by side, so their facing edges are drawn to meet.
     */
    static int joins(Level level, List<BlockPos> run, BlockState state) {
        if (run.isEmpty()) return 0;
        Direction facing = state.getValue(FurnitureBlock.FACING);
        Block block = state.getBlock();
        int out = 0;
        if (column(level, run.get(0).relative(facing.getCounterClockWise()), block, facing)) out |= 1;
        if (column(level, run.get(run.size() - 1).relative(facing.getClockWise()), block, facing)) out |= 2;
        return out;
    }

    private static boolean column(Level level, BlockPos side, Block block, Direction facing) {
        for (int dy = 1; dy <= JOIN_RANGE; dy++) {
            if (continues(level, side.above(dy), block, facing) || continues(level, side.below(dy), block, facing)) return true;
        }
        return false;
    }

    private static boolean continues(Level level, BlockPos pos, Block block, Direction facing) {
        BlockState other = level.getBlockState(pos);
        return other.getBlock() == block && other.getValue(FurnitureBlock.FACING) == facing;
    }

    /** One dye recolours the whole run, so a border does not turn into a patchwork. */
    static boolean dye(Level level, BlockPos origin, BlockState state, DyeColor color) {
        List<BlockPos> run = run(level, origin, state);
        boolean changed = false;
        for (BlockPos p : run) {
            BlockState s = level.getBlockState(p);
            if (s.getValue(FurnitureBlock.COLOR) == color) continue;
            level.setBlock(p, s.setValue(FurnitureBlock.COLOR, color), Block.UPDATE_ALL);
            changed = true;
        }
        return changed;
    }

    /** Right-click or the wrench: the same settings screen as the other stage pieces. */
    static InteractionResult openMenu(Level level, BlockPos pos) {
        if (level.isClientSide) {
            DistExecutor.unsafeRunWhenOn(Dist.CLIENT, () -> () -> ClientHooks.openDrapeScreen(pos));
        }
        return InteractionResult.sidedSuccess(level.isClientSide);
    }
}

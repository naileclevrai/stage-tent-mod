package com.nailec.stagetents.furniture;

import com.nailec.stagetents.ModRegistry;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.game.ClientGamePacketListener;
import net.minecraft.network.protocol.game.ClientboundBlockEntityDataPacket;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.shapes.VoxelShape;

import java.util.List;
import java.util.function.Supplier;

/**
 * Present so the cloth can be drawn as a mesh. The settings live on the block. It also caches the run it belongs to,
 * the culling box and the collision shape, which were rebuilt from a world scan on every call.
 */
public class DrapeBlockEntity extends BlockEntity {
    /** NBT keys of the curtain settings. They were block-state properties up to 1.1.0, see {@link CurtainMigration}. */
    public static final String TAG_DROP = "CurtainDrop";
    public static final String TAG_OPEN = "CurtainOpen";
    public static final String TAG_MODE = "CurtainMode";

    /**
     * How a curtain hangs. Kept here rather than in the block state: drop x open x mode x colour x facing x
     * neighbours made 311,040 states for one block.
     */
    private int drop = CurtainBlock.DEFAULT_DROP;
    private int open = CurtainBlock.DEFAULT_OPEN;
    private CurtainBlock.Mode mode = CurtainBlock.Mode.CLOSED;

    private List<BlockPos> run;
    private int runIndex;
    private int joins;
    private int runRevision = -1;
    private BlockState runState;

    private List<BlockPos> boxRun;
    private BlockState boxState;
    private int boxDrop;
    private AABB box;

    private List<BlockPos> shapeRun;
    private BlockState shapeState;
    private VoxelShape shape;

    public DrapeBlockEntity(BlockPos pos, BlockState state) {
        super(ModRegistry.DRAPE_BE.get(), pos, state);
        Drapes.touch();
    }

    @Override
    public void onLoad() {
        super.onLoad();
        Drapes.touch();
    }

    @Override
    public void setRemoved() {
        super.setRemoved();
        Drapes.touch();
    }

    @Override
    @SuppressWarnings("deprecation")
    public void setBlockState(BlockState state) {
        super.setBlockState(state);
        Drapes.touch();
    }

    public int drop() {
        return drop;
    }

    public int open() {
        return open;
    }

    public CurtainBlock.Mode mode() {
        return mode;
    }

    /** Changes how the curtain hangs, saves it and tells the clients. */
    public void setCurtain(CurtainBlock.Mode mode, int drop, int open) {
        drop = net.minecraft.util.Mth.clamp(drop, CurtainBlock.MIN_DROP, CurtainBlock.MAX_DROP);
        open = net.minecraft.util.Mth.clamp(open, 0, CurtainBlock.MAX_OPEN);
        if (mode == this.mode && drop == this.drop && open == this.open) return;
        this.mode = mode;
        this.drop = drop;
        this.open = open;
        shape = null;
        Drapes.touch();
        setChanged();
        if (level != null && !level.isClientSide) {
            level.sendBlockUpdated(worldPosition, getBlockState(), getBlockState(), Block.UPDATE_CLIENTS);
        }
    }

    @Override
    public void load(CompoundTag tag) {
        super.load(tag);
        if (tag.contains(TAG_DROP)) drop = net.minecraft.util.Mth.clamp(tag.getInt(TAG_DROP), CurtainBlock.MIN_DROP, CurtainBlock.MAX_DROP);
        if (tag.contains(TAG_OPEN)) open = net.minecraft.util.Mth.clamp(tag.getInt(TAG_OPEN), 0, CurtainBlock.MAX_OPEN);
        if (tag.contains(TAG_MODE)) mode = CurtainBlock.Mode.byName(tag.getString(TAG_MODE));
        shape = null;
        Drapes.touch();
    }

    @Override
    protected void saveAdditional(CompoundTag tag) {
        super.saveAdditional(tag);
        if (getBlockState().getBlock() instanceof CurtainBlock) {
            tag.putInt(TAG_DROP, drop);
            tag.putInt(TAG_OPEN, open);
            tag.putString(TAG_MODE, mode.getSerializedName());
        }
    }

    @Override
    public CompoundTag getUpdateTag() {
        CompoundTag tag = new CompoundTag();
        saveAdditional(tag);
        return tag;
    }

    @Override
    public Packet<ClientGamePacketListener> getUpdatePacket() {
        return ClientboundBlockEntityDataPacket.create(this);
    }

    /** The run through this block, rescanned only after a drape somewhere changed. */
    public List<BlockPos> run() {
        BlockState state = getBlockState();
        if (level == null) return List.of(worldPosition);
        int rev = Drapes.revision();
        if (run == null || rev != runRevision || state != runState) {
            List<BlockPos> fresh = Drapes.scan(level, worldPosition, state);
            if (state.getBlock() instanceof CurtainBlock || state.getBlock() instanceof PendrillonBlock) {
                // Publish one shared run so the other anchors need no scan.
                for (int index = 0; index < fresh.size(); index++) {
                    if (level.getBlockEntity(fresh.get(index)) instanceof DrapeBlockEntity member) {
                        member.cacheRun(fresh, index, rev, member.getBlockState());
                    }
                }
                if (runRevision != rev || runState != state) {
                    cacheRun(fresh, fresh.indexOf(worldPosition), rev, state);
                }
                return run;
            }
            // Keep the old list when nothing moved, so the box and shape caches stay valid.
            if (!fresh.equals(run)) {
                run = fresh;
                runIndex = fresh.indexOf(worldPosition);
            }
            joins = Drapes.joins(level, run, state);
            runRevision = rev;
            runState = state;
        }
        return run;
    }

    private void cacheRun(List<BlockPos> positions, int index, int revision, BlockState state) {
        run = positions;
        runIndex = index;
        joins = 0;
        runRevision = revision;
        runState = state;
    }

    /** Runs of the same drape beside this one at another height, see {@link Drapes#joins}. */
    public int joins() {
        run();
        return joins;
    }

    /** Where this block sits in {@link #run()}. */
    public int runIndex() {
        run();
        return runIndex;
    }

    /** The collision shape for this state and run, built once. */
    public VoxelShape shape(BlockState state, Supplier<VoxelShape> build) {
        List<BlockPos> r = run();
        if (shape == null || shapeRun != r || shapeState != state) {
            shape = build.get();
            shapeRun = r;
            shapeState = state;
        }
        return shape;
    }

    /**
     * The mesh is the whole run, and a leg rises far above its foot. Culling uses this box, including the pass that
     * draws block entities whose own chunk is off screen. A one-block box drops the cloth as soon as the foot leaves
     * the view.
     */
    @Override
    public AABB getRenderBoundingBox() {
        Level level = getLevel();
        if (level == null) return new AABB(worldPosition);
        BlockState state = getBlockState();
        List<BlockPos> r = run();
        if (box != null && boxRun == r && boxState == state && boxDrop == drop) return box;
        boxRun = r;
        boxState = state;
        boxDrop = drop;
        if (r.isEmpty()) return box = new AABB(worldPosition).inflate(1);
        int height = state.getBlock() instanceof PendrillonBlock ? state.getValue(PendrillonBlock.HEIGHT) : 1;
        double drop = 0;
        if (state.getBlock() instanceof FriseBlock) drop = FriseBlock.length(state.getValue(FriseBlock.DROP));
        else if (state.getBlock() instanceof CurtainBlock) drop = CurtainBlock.length(this.drop);
        int minX = Integer.MAX_VALUE, minZ = Integer.MAX_VALUE;
        int maxX = Integer.MIN_VALUE, maxZ = Integer.MIN_VALUE;
        for (BlockPos p : r) {
            minX = Math.min(minX, p.getX());
            minZ = Math.min(minZ, p.getZ());
            maxX = Math.max(maxX, p.getX());
            maxZ = Math.max(maxZ, p.getZ());
        }
        return box = new AABB(minX, worldPosition.getY() - drop, minZ, maxX + 1, worldPosition.getY() + height, maxZ + 1).inflate(1.5);
    }
}

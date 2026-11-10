package com.nailec.stagetents.furniture;

import com.nailec.stagetents.ModRegistry;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.game.ClientGamePacketListener;
import net.minecraft.network.protocol.game.ClientboundBlockEntityDataPacket;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.AABB;

/** Layout seed of a drinks fridge. Zero (structures, /setblock) falls back to a seed made from the position. */
public class DrinksFridgeBlockEntity extends BlockEntity {
    private long seed;

    public DrinksFridgeBlockEntity(BlockPos pos, BlockState state) {
        super(ModRegistry.DRINKS_FRIDGE_BE.get(), pos, state);
    }

    /** Seed the renderer lays the drinks out from. Stable for a given fridge. */
    public long layoutSeed() {
        if (seed != 0) return seed;
        long h = worldPosition.asLong() * 0x9E3779B97F4A7C15L;
        return h ^ (h >>> 29) ^ 0x5DEECE66DL;
    }

    public void restock(long newSeed) {
        seed = newSeed == 0 ? 1 : newSeed;
        setChanged();
        if (level != null && !level.isClientSide) {
            BlockState state = getBlockState();
            level.sendBlockUpdated(worldPosition, state, state, Block.UPDATE_CLIENTS);
        }
    }

    @Override
    public AABB getRenderBoundingBox() {
        return new AABB(worldPosition, worldPosition.offset(1, 2, 1));
    }

    @Override
    protected void saveAdditional(CompoundTag tag) {
        super.saveAdditional(tag);
        if (seed != 0) tag.putLong("Seed", seed);
    }

    @Override
    public void load(CompoundTag tag) {
        super.load(tag);
        seed = tag.getLong("Seed");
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
}

package com.nailec.stagetents.furniture;

import net.minecraft.core.BlockPos;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.DyeColor;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.EntityBlock;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.BlockHitResult;

/**
 * Two-block NaileCola drinks fridge: purple cabinet, lit header, glass door. The drinks behind the glass are drawn
 * by the block entity from a layout seed, so every fridge is stocked its own way. Sneak-click with an empty hand
 * restocks it with a new layout.
 */
public class DrinksFridgeBlock extends MultiPropBlock implements EntityBlock {
    public DrinksFridgeBlock(Properties props) {
        super(props, Spec.of(true, DyeColor.PURPLE, new double[]{0.5, 0, 1, 15.5, 31.5, 15.5}), new int[][]{{0, 0}, {0, 1}});
    }

    @Override
    public void setPlacedBy(Level level, BlockPos pos, BlockState state, LivingEntity placer, ItemStack stack) {
        super.setPlacedBy(level, pos, state, placer, stack);
        if (!level.isClientSide && level.getBlockEntity(pos) instanceof DrinksFridgeBlockEntity be) be.restock(level.random.nextLong());
    }

    @Override
    @SuppressWarnings("deprecation")
    public InteractionResult use(BlockState state, Level level, BlockPos pos, Player player, InteractionHand hand, BlockHitResult hit) {
        if (!player.isShiftKeyDown() || !player.getItemInHand(hand).isEmpty()) return InteractionResult.PASS;
        if (!level.isClientSide && level.getBlockEntity(pos) instanceof DrinksFridgeBlockEntity be) {
            be.restock(level.random.nextLong());
            level.playSound(null, pos, SoundEvents.BOTTLE_FILL, SoundSource.BLOCKS, 0.6F, 1.3F);
        }
        return InteractionResult.sidedSuccess(level.isClientSide);
    }

    @Override
    public BlockEntity newBlockEntity(BlockPos pos, BlockState state) {
        return new DrinksFridgeBlockEntity(pos, state);
    }
}

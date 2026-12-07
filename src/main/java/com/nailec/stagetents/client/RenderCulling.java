package com.nailec.stagetents.client;

import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.PoseStack;
import net.minecraft.core.BlockPos;
import net.minecraft.world.phys.AABB;
import org.joml.Matrix4f;

/** Conservative whole-object clipping in the actual render pass, including off-screen anchor passes. */
final class RenderCulling {
    private static final Matrix4f CLIP = new Matrix4f();
    private RenderCulling() {}

    static boolean visible(PoseStack.Pose pose, AABB localBounds) {
        CLIP.set(RenderSystem.getProjectionMatrix()).mul(RenderSystem.getModelViewMatrix()).mul(pose.pose());
        return visible(CLIP, localBounds, 0, 0, 0);
    }

    static boolean visible(PoseStack.Pose pose, AABB worldBounds, BlockPos origin) {
        CLIP.set(RenderSystem.getProjectionMatrix()).mul(RenderSystem.getModelViewMatrix()).mul(pose.pose());
        return visible(CLIP, worldBounds, origin.getX(), origin.getY(), origin.getZ());
    }

    static boolean visible(Matrix4f clip, AABB bounds, double x, double y, double z) {
        return clip.testAab((float) (bounds.minX - x), (float) (bounds.minY - y), (float) (bounds.minZ - z),
                (float) (bounds.maxX - x), (float) (bounds.maxY - y), (float) (bounds.maxZ - z));
    }
}

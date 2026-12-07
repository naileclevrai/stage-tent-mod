package com.nailec.stagetents.client;

import com.mojang.blaze3d.platform.NativeImage;
import com.nailec.stagetents.furniture.CurtainBlock;
import com.nailec.stagetents.furniture.Drapes;
import net.minecraft.client.renderer.texture.SpriteContents;
import net.minecraft.client.renderer.texture.TextureAtlasSprite;
import net.minecraft.client.resources.metadata.animation.AnimationMetadataSection;
import net.minecraft.client.resources.metadata.animation.FrameSize;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.level.Level;

import java.util.List;
import java.util.function.Predicate;

public final class DrapeConstructionCheck {
    public static void main(String[] args) throws Exception {
        net.minecraft.SharedConstants.tryDetectVersion();
        net.minecraft.server.Bootstrap.bootStrap();
        checkRun();
        try (var contents = new SpriteContents(new ResourceLocation("stagetents", "test"),
                new FrameSize(16, 16), new NativeImage(16, 16, false), AnimationMetadataSection.EMPTY)) {
            var sprite = new RenderSubmissionCheck.Sprite(contents);
            var build = Class.forName(DrapeRenderer.class.getName() + "$Build");
            var constructor = build.getDeclaredConstructor(Level.class, BlockPos.class, Direction.class);
            constructor.setAccessible(true);
            var curtain = DrapeRenderer.class.getDeclaredMethod("curtain", build, TextureAtlasSprite.class,
                    int.class, float[].class, CurtainBlock.Mode.class, int.class, float.class);
            curtain.setAccessible(true);
            var solidCount = build.getDeclaredField("solidCount");
            solidCount.setAccessible(true);
            var pendrillon = DrapeRenderer.class.getDeclaredMethod("pendrillon", build,
                    TextureAtlasSprite.class, TextureAtlasSprite.class, int.class, float.class, float[].class);
            pendrillon.setAccessible(true);
            for (int width : new int[]{1, 64, 131, 512}) {
                Object leg = constructor.newInstance(null, BlockPos.ZERO, Direction.NORTH);
                pendrillon.invoke(null, leg, sprite, sprite, width, 31.94F, new float[]{0.4F, 0.5F, 0.6F});
                if (solidCount.getInt(leg) != 12) throw new AssertionError("Pendrillon geometry grew with width");
                for (CurtainBlock.Mode mode : CurtainBlock.Mode.values()) {
                    Object builder = constructor.newInstance(null, BlockPos.ZERO, Direction.NORTH);
                    curtain.invoke(null, builder, sprite, width, new float[]{0.4F, 0.5F, 0.6F}, mode, 6, 12F);
                    int quads = solidCount.getInt(builder);
                    int expected = switch (mode) {
                        case CLOSED -> 6;
                        case PARTED -> 12;
                        case TIED -> 20;
                    };
                    if (quads != expected) throw new AssertionError(mode + ": " + quads + " quads at width " + width);
                }
            }
        }
        System.out.println("131 anchors share one canonical run; pendrillons use 12 quads with the rail, and curtains use 6/12/20 cloth quads regardless of width.");
    }

    private static void checkRun() throws Exception {
        var scan = Drapes.class.getDeclaredMethod("scanStraightRun", BlockPos.class, Direction.class, Predicate.class);
        scan.setAccessible(true);
        for (Direction right : Direction.Plane.HORIZONTAL) {
            List<BlockPos> positions = java.util.stream.IntStream.range(0, 131)
                    .mapToObj(index -> new BlockPos(-19, 20, -19).relative(right, index)).toList();
            for (BlockPos anchor : positions) {
                Object run = scan.invoke(null, anchor, right, (Predicate<BlockPos>) positions::contains);
                if (!positions.equals(run)) throw new AssertionError("Wrong run from " + anchor + " facing " + right);
            }
            var separated = new java.util.HashSet<>(positions);
            separated.remove(positions.get(65));
            if (!positions.subList(66, 131).equals(scan.invoke(null, positions.get(130), right,
                    (Predicate<BlockPos>) separated::contains))) throw new AssertionError("Run crossed a gap");
        }
    }
}

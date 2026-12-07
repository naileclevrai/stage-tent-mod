package com.nailec.stagetents.client;

import com.mojang.blaze3d.vertex.*;
import com.mojang.blaze3d.platform.NativeImage;
import net.minecraft.client.renderer.texture.*;
import net.minecraft.client.resources.metadata.animation.*;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.client.renderer.LightTexture;
import net.minecraft.client.renderer.texture.OverlayTexture;
import org.joml.Matrix3f;
import org.joml.Matrix4f;
import java.nio.ByteBuffer;
import java.util.*;

/** Packed-buffer equivalence and a CPU-only submission benchmark against the original MeshKit loop. */
public final class RenderSubmissionCheck {
    static final class Sprite extends TextureAtlasSprite {
        Sprite(SpriteContents contents) { super(new ResourceLocation("stagetents", "test"), contents, 1024, 1024, 112, 224); }
    }
    static void original(MeshKit.Mesh mesh, PoseStack.Pose pose, VertexConsumer vc,
                         TextureAtlasSprite plain, TextureAtlasSprite decals, int light) {
        Matrix4f m = pose.pose();
        Matrix3f n = pose.normal();
        float pu = (plain.getU0() + plain.getU1()) * 0.5f, pv = (plain.getV0() + plain.getV1()) * 0.5f;
        float du0 = decals.getU0(), du1 = decals.getU1(), dv0 = decals.getV0(), dv1 = decals.getV1();
        for (int q = 0; q < mesh.quads; q++) {
            int material = mesh.mat[q];
            boolean printed = material == MeshKit.DECAL || material == MeshKit.DECAL_GLOW;
            int lit = material == MeshKit.GLOW || material == MeshKit.DECAL_GLOW ? LightTexture.FULL_BRIGHT : light;
            int argb = mesh.color[q];
            int r = (argb >> 16) & 255, g = (argb >> 8) & 255, b = argb & 255;
            int base = q * 12;
            for (int v = 0; v < 4; v++) {
                int i = base + v * 3;
                float uu = printed ? du0 + mesh.uv[q * 8 + v * 2] * (du1 - du0) : pu;
                float vv = printed ? dv0 + mesh.uv[q * 8 + v * 2 + 1] * (dv1 - dv0) : pv;
                vc.vertex(m, mesh.xyz[i], mesh.xyz[i + 1], mesh.xyz[i + 2]).color(r, g, b, 255).uv(uu, vv)
                        .overlayCoords(OverlayTexture.NO_OVERLAY).uv2(lit).normal(n, 0, 1, 0).endVertex();
            }
        }
    }
    static byte[] packed(MeshKit.Mesh mesh, PoseStack.Pose pose, Sprite sprite, boolean before) {
        BufferBuilder bb = new BufferBuilder(1 << 20);
        bb.begin(VertexFormat.Mode.QUADS, DefaultVertexFormat.NEW_ENTITY);
        if (before) original(mesh, pose, bb, sprite, sprite, 0x00C000D0);
        else mesh.draw(pose, bb, sprite, sprite, 0x00C000D0);
        BufferBuilder.RenderedBuffer result = bb.end();
        ByteBuffer vertices = result.vertexBuffer();
        byte[] bytes = new byte[vertices.remaining()]; vertices.get(bytes);
        result.release();
        return bytes;
    }
    public static void main(String[] args) {
        NativeImage image = new NativeImage(16,16,false);
        try (SpriteContents contents = new SpriteContents(new ResourceLocation("stagetents","test"),
                     new FrameSize(16,16), image, AnimationMetadataSection.EMPTY)) {
            Sprite sprite = new Sprite(contents);
            MeshKit.Builder colors = new MeshKit.Builder().flat(true);
            for (int i = 0; i < 256; i++) colors.quad(0,0,0,1,0,0,1,1,0,0,1,0,
                    0xFF000000 | (i << 16) | ((255-i) << 8) | i, i%4);
            List<MeshKit.Mesh> meshes = List.of(colors.finish(), DrinksFridgeRenderer.build(42));
            for (MeshKit.Mesh mesh : meshes) for (int facing=0; facing<4; facing++) {
                PoseStack pose = new PoseStack();
                pose.translate(-12.25, 3.5, -24.75);
                pose.mulPose(com.mojang.math.Axis.YP.rotationDegrees(facing*90 + 17));
                pose.mulPose(com.mojang.math.Axis.XP.rotationDegrees(-23));
                pose.scale(1.2F,0.8F,1.1F);
                byte[] before = packed(mesh,pose.last(),sprite,true), after = packed(mesh,pose.last(),sprite,false);
                // Padding bytes in NEW_ENTITY are unspecified; compare all meaningful bytes.
                if (before.length != after.length) throw new AssertionError("Buffer length");
                for (int i=0;i<before.length;i++) if (i%36 != 35 && before[i] != after[i])
                    throw new AssertionError("Packed attribute mismatch at byte " + i + " before=" + before[i] + " after=" + after[i]);
            }
            System.out.println("Packed vertices: all 256 colours, materials, orientations and scaled normals match the old loop");
            checkTubes(sprite);
            benchmark(meshes.get(1), sprite);
        }
    }
    static void checkTubes(Sprite sprite) {
        List<List<net.minecraft.world.phys.Vec3>> routes=List.of(
                List.of(new net.minecraft.world.phys.Vec3(0,0,0),new net.minecraft.world.phys.Vec3(5,0,0)),
                List.of(new net.minecraft.world.phys.Vec3(0,0,0),new net.minecraft.world.phys.Vec3(0,5,0)),
                List.of(new net.minecraft.world.phys.Vec3(0,0,0),new net.minecraft.world.phys.Vec3(0,0,0)),
                List.of(new net.minecraft.world.phys.Vec3(-3,2,1),new net.minecraft.world.phys.Vec3(2,-1,4),
                        new net.minecraft.world.phys.Vec3(2,-1,4),new net.minecraft.world.phys.Vec3(5,2,-2)));
        PoseStack pose=new PoseStack(); pose.translate(2.25,-1,-3); pose.mulPose(com.mojang.math.Axis.YP.rotationDegrees(27));
        for (int i=0;i<routes.size();i++) {
            BufferBuilder bb=new BufferBuilder(1<<20);
            bb.begin(VertexFormat.Mode.QUADS,DefaultVertexFormat.NEW_ENTITY);
            MeshKit.Mesh mesh=DraftHoseRenderer.tubeMesh(routes.get(i),0xFF1A4E86,0.011F);
            var bounds=mesh.bounds();
            for(int k=0;k<mesh.xyz.length;k+=3) if(mesh.xyz[k]<bounds.minX || mesh.xyz[k]>bounds.maxX
                    || mesh.xyz[k+1]<bounds.minY || mesh.xyz[k+1]>bounds.maxY
                    || mesh.xyz[k+2]<bounds.minZ || mesh.xyz[k+2]>bounds.maxZ) throw new AssertionError("Tube outside culling bounds");
            mesh.draw(pose.last(),bb,sprite,sprite,0x00C000D0);
            var a=bb.end();
            ByteBuffer av=a.vertexBuffer();
            int[] expectedBytes={12096,12096,2592,26784};
            long[] expectedHashes={-3927337688138476287L,-3508490226448802367L,-9188586082305003071L,1449651879518617857L};
            if (av.remaining()!=expectedBytes[i]) throw new AssertionError("Tube size");
            long hash=1;
            for (int k=0;k<av.remaining();k++) {
                if (k%36==35) continue;
                hash=hash*31+av.get(k);
            }
            System.out.println("Tube "+i+" bytes="+av.remaining()+" hash="+hash);
            if (hash!=expectedHashes[i]) throw new AssertionError("Tube attributes changed " +i);
            a.release();
        }
        List<net.minecraft.world.phys.Vec3> mutable=new ArrayList<>(routes.get(0));
        MeshKit.Mesh first=DraftHoseRenderer.tubeMesh(mutable,0xFF1A4E86,0.011F);
        mutable.set(1,new net.minecraft.world.phys.Vec3(7,0,0));
        if (DraftHoseRenderer.tubeMesh(mutable,0xFF1A4E86,0.011F)==first) throw new AssertionError("Stale route");
        if (DraftHoseRenderer.tubeMesh(routes.get(0),0xFF1A4E86,0.011F)!=first) throw new AssertionError("Cache lost immutable key");
        var route=routes.get(3);
        for (int i=0;i<1000;i++) DraftHoseRenderer.tubeMesh(route,0xFF1A4E86,0.011F);
        com.sun.management.ThreadMXBean bean=(com.sun.management.ThreadMXBean) java.lang.management.ManagementFactory.getThreadMXBean();
        long tid=Thread.currentThread().getId(), before=bean.getThreadAllocatedBytes(tid), start=System.nanoTime();
        for (int i=0;i<300;i++) DraftHoseRenderer.buildTube(route,0xFF1A4E86,0.011F);
        long buildNs=System.nanoTime()-start, buildBytes=bean.getThreadAllocatedBytes(tid)-before;
        before=bean.getThreadAllocatedBytes(tid); start=System.nanoTime();
        for (int i=0;i<300;i++) DraftHoseRenderer.tubeMesh(route,0xFF1A4E86,0.011F);
        long cacheNs=System.nanoTime()-start, cacheBytes=bean.getThreadAllocatedBytes(tid)-before;
        System.out.println("Tube 300 lookups/builds: buildNs="+buildNs+" cacheNs="+cacheNs+" buildAllocatedBytes="+buildBytes+" cacheAllocatedBytes="+cacheBytes);
        for (int i=0;i<300;i++) DraftHoseRenderer.tubeMesh(routes.get(0),0xFF000000 | i,0.011F);
        if (DraftHoseRenderer.cacheBytes()>8L*1024*1024) throw new AssertionError("Tube cache budget");
        DraftHoseRenderer.clearCache();
        if (DraftHoseRenderer.cacheBytes()!=0) throw new AssertionError("Tube cache retained bytes");
    }
    static void benchmark(MeshKit.Mesh mesh, Sprite sprite) {
        BufferBuilder bb = new BufferBuilder(1 << 20);
        PoseStack.Pose pose = new PoseStack().last();
        for (int i=0;i<400;i++) { run(bb,mesh,pose,sprite,true); run(bb,mesh,pose,sprite,false); }
        long[] before = new long[7], after = new long[7];
        for (int round=0;round<7;round++) {
            for (int path=0;path<2;path++) {
                boolean old = ((round+path)&1)==0;
                long start = System.nanoTime();
                for (int i=0;i<300;i++) run(bb,mesh,pose,sprite,old);
                long ns = System.nanoTime()-start;
                (old ? before : after)[round]=ns;
            }
        }
        Arrays.sort(before); Arrays.sort(after);
        System.out.println("CPU BufferBuilder benchmark 300 draws median: oldNs="+before[3]+" bulkNs="+after[3]
                +" ratio="+(double)after[3]/before[3]+" quads="+mesh.quads);
    }
    static void run(BufferBuilder bb, MeshKit.Mesh mesh, PoseStack.Pose pose, Sprite sprite, boolean old) {
        bb.begin(VertexFormat.Mode.QUADS,DefaultVertexFormat.NEW_ENTITY);
        if (old) original(mesh,pose,bb,sprite,sprite,0x00C000D0);
        else mesh.draw(pose,bb,sprite,sprite,0x00C000D0);
        bb.end().release();
    }
}

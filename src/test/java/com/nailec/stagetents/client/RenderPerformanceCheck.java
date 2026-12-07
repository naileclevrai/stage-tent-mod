package com.nailec.stagetents.client;

import com.mojang.blaze3d.vertex.PoseStack;
import java.lang.reflect.*;
import java.util.*;

/** Offline regression checks; no world or GPU needed. */
public final class RenderPerformanceCheck {
    static final class Sink implements com.mojang.blaze3d.vertex.VertexConsumer {
        long n, hash = 1;
        void add(double v) { hash = hash * 31 + Double.doubleToLongBits(v); }
        public Sink vertex(double x, double y, double z) { add(x); add(y); add(z); return this; }
        public Sink color(int r, int g, int b, int a) { add(r); add(g); add(b); add(a); return this; }
        public Sink uv(float u, float v) { add(u); add(v); return this; }
        public Sink overlayCoords(int u, int v) { add(u); add(v); return this; }
        public Sink uv2(int u, int v) { add(u); add(v); return this; }
        public Sink normal(float x, float y, float z) { add(x); add(y); add(z); return this; }
        public void endVertex() { n++; }
        public void defaultColor(int r, int g, int b, int a) {}
        public void unsetDefaultColor() {}
    }
    static long hash(MeshKit.Mesh mesh) {
        long h = 1;
        h = h * 31 + Arrays.hashCode(mesh.xyz);
        h = h * 31 + Arrays.hashCode(mesh.uv);
        h = h * 31 + Arrays.hashCode(mesh.mat);
        return h * 31 + Arrays.hashCode(mesh.color);
    }
    public static void main(String[] args) throws Exception {
        checkCulling();
        checkFridgeCache();
        long near = 0, mid = 0, far = 0, fingerprint = 1;
        for (long seed = 0; seed < 64; seed++) {
            MeshKit.Mesh a = DrinksFridgeRenderer.build(seed, 8);
            MeshKit.Mesh b = DrinksFridgeRenderer.build(seed, 6);
            MeshKit.Mesh c = DrinksFridgeRenderer.build(seed, 4);
            if (!(c.quads < b.quads && b.quads < a.quads)) throw new AssertionError("LOD reduction " + seed);
            if (hash(a) != hash(DrinksFridgeRenderer.build(seed, 8))) throw new AssertionError("Unstable seed");
            for (float f : c.xyz) if (!Float.isFinite(f)) throw new AssertionError("Nonfinite vertex");
            fingerprint = fingerprint * 31 + hash(a);
            near += a.quads; mid += b.quads; far += c.quads;
        }
        // Fingerprint captured from the unmodified HEAD renderer over seeds 0..63.
        if (fingerprint != -5094199064643333829L) throw new AssertionError("Near geometry changed");
        if (DrinksFridgeRenderer.selectSides(8, 17) != 8
                || DrinksFridgeRenderer.selectSides(6, 17) != 6
                || DrinksFridgeRenderer.selectSides(4, 30) != 4
                || DrinksFridgeRenderer.selectSides(6, 30) != 6
                || DrinksFridgeRenderer.selectSides(4, 10) != 8) throw new AssertionError("Hysteresis");
        System.out.println("64 seeds quads near=" + near + " mid=" + mid + " far=" + far + " fingerprint=" + fingerprint);
        // Original full-grid renderer: all emitted positions, colours, UV, light and normals.
        long[] checksums = {-6136856017267089407L, -7168652587677868031L, -2869263949765795839L};
        long[] counts = {816, 432, 240};
        float[] distances = {10, 40, 80};
        for (int i = 0; i < distances.length; i++) {
            Sink actual = draw(DrapeRenderer.class, distances[i]);
            if (actual.n != counts[i] || actual.hash != checksums[i])
                throw new AssertionError("Drape output changed at " + distances[i]);
            System.out.println("Drape distance=" + distances[i] + " vertices=" + actual.n + " checksum=" + actual.hash);
        }
    }
    @SuppressWarnings("unchecked")
    static Sink draw(Class<?> renderer, float distance) throws Exception {
        Class<?> meshType = Class.forName(renderer.getName() + "$Mesh");
        Class<?> sheetType = Class.forName(renderer.getName() + "$Sheet");
        Object mesh = create(meshType), sheet = create(sheetType);
        int cols = 12, rows = 17, n = (cols + 1) * (rows + 1);
        put(sheet, "cols", cols); put(sheet, "rows", rows);
        for (String name : new String[]{"x","y","z0","sa","sb","sc","u","v","r","g","b"}) {
            float[] values = new float[n];
            for (int c = 0; c <= cols; c++) for (int r = 0; r <= rows; r++) {
                int i = c * (rows + 1) + r;
                values[i] = switch (name) {
                    case "x" -> c * 0.1F;
                    case "y" -> -r * 0.2F;
                    case "z0" -> (float) Math.sin(c) * 0.03F;
                    case "sa", "sb", "sc" -> r * 0.0005F;
                    default -> 0.5F;
                };
            }
            put(sheet, name, values);
        }
        put(sheet, "w1", 0.065F); put(sheet, "w2", 0.11F); put(sheet, "ph2", 0.4F);
        put(sheet, "quadCell", new int[cols * rows]);
        Field sheets = meshType.getDeclaredField("sheets"); sheets.setAccessible(true);
        ((List<Object>) sheets.get(mesh)).add(sheet);
        put(mesh, "cellLight", new int[]{15728880}); put(mesh, "solids", new float[0]);
        PoseStack pose = new PoseStack(); pose.translate(0, 0, -distance);
        Method emit = renderer.getDeclaredMethod("emit", com.mojang.blaze3d.vertex.VertexConsumer.class,
                PoseStack.Pose.class, meshType, double.class, int.class);
        emit.setAccessible(true);
        Sink sink = new Sink();
        emit.invoke(null, sink, pose.last(), mesh, 123.4, 15728880);
        return sink;
    }
    static void checkFridgeCache() throws Exception {
        Class<?> keyType=Class.forName(DrinksFridgeRenderer.class.getName()+"$Key");
        Constructor<?> keyCtor=keyType.getDeclaredConstructors()[0];keyCtor.setAccessible(true);
        Method cached=DrinksFridgeRenderer.class.getDeclaredMethod("cached",keyType);cached.setAccessible(true);
        Object[] entries=new Object[64];
        DrinksFridgeRenderer.clearCache();
        for(int i=0;i<64;i++) entries[i]=cached.invoke(null,keyCtor.newInstance((long)i,8));
        for(int i=0;i<64;i++) if(entries[i]!=cached.invoke(null,keyCtor.newInstance((long)i,8)))
            throw new AssertionError("64 near variants must fit without cache thrashing");
        for(int i=64;i<192;i++) cached.invoke(null,keyCtor.newInstance((long)i,4));
        if(DrinksFridgeRenderer.cacheBytes()>48L*1024*1024) throw new AssertionError("Fridge cache budget");
        DrinksFridgeRenderer.clearCache();
        if(DrinksFridgeRenderer.cacheBytes()!=0 || DrinksFridgeRenderer.gpuBytes()!=0) throw new AssertionError("Cache retained resources");
        System.out.println("Fridge cache: 64 detailed seeds fit, eviction bounded, clear releases accounting");
    }
    static void checkCulling() {
        org.joml.Matrix4f clip = new org.joml.Matrix4f().perspective((float) Math.PI / 2, 1, 0.1F, 500);
        double x=30000000, y=100, z=-30000000;
        net.minecraft.world.phys.AABB visible = new net.minecraft.world.phys.AABB(x-1,y-1,z-10,x+1,y+1,z-8);
        net.minecraft.world.phys.AABB wide = new net.minecraft.world.phys.AABB(x-30,y-1,z-10,x+30,y+1,z-8);
        net.minecraft.world.phys.AABB behind = new net.minecraft.world.phys.AABB(x-1,y-1,z+8,x+1,y+1,z+10);
        net.minecraft.world.phys.AABB side = new net.minecraft.world.phys.AABB(x+30,y-1,z-10,x+32,y+1,z-8);
        net.minecraft.world.phys.AABB inside = new net.minecraft.world.phys.AABB(x-1,y-1,z-1,x+1,y+1,z+1);
        if (!RenderCulling.visible(clip, visible,x,y,z) || !RenderCulling.visible(clip,wide,x,y,z)
                || !RenderCulling.visible(clip,inside,x,y,z) || RenderCulling.visible(clip,behind,x,y,z)
                || RenderCulling.visible(clip,side,x,y,z)) throw new AssertionError("Run culling");
        System.out.println("Culling: visible cloth, off-screen anchors, camera inside and distant origins verified");
    }
    static Object create(Class<?> type) throws Exception {
        Constructor<?> ctor = type.getDeclaredConstructor(); ctor.setAccessible(true); return ctor.newInstance();
    }
    static void put(Object o, String name, Object value) throws Exception {
        Field field = o.getClass().getDeclaredField(name); field.setAccessible(true); field.set(o, value);
    }
}

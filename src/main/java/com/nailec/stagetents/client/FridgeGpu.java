package com.nailec.stagetents.client;

import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.*;
import com.mojang.logging.LogUtils;
import com.nailec.stagetents.StageTents;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.ShaderInstance;
import net.minecraft.client.renderer.LightTexture;
import net.minecraft.client.renderer.texture.TextureAtlasSprite;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.inventory.InventoryMenu;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.client.event.RegisterShadersEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.ModList;
import net.minecraftforge.fml.common.Mod;

import java.io.IOException;

/** Persistent static contents. Dynamic light and pose are uniforms, not vertex uploads. */
@Mod.EventBusSubscriber(modid = StageTents.MOD_ID, bus = Mod.EventBusSubscriber.Bus.MOD, value = Dist.CLIENT)
public final class FridgeGpu implements AutoCloseable {
    private static final boolean ENABLED = Boolean.parseBoolean(System.getProperty("stagetents.fridgeGpu", "true"));
    private static ShaderInstance shader;
    private static BufferBuilder staging;
    private static Boolean backendSupported;
    private final MeshKit.Mesh mesh;
    private VertexBuffer buffer;

    FridgeGpu(MeshKit.Mesh mesh) { this.mesh = mesh; }

    @SubscribeEvent
    public static void register(RegisterShadersEvent event) {
        shader = null;
        if (!ENABLED) return;
        try {
            event.registerShader(new ShaderInstance(event.getResourceProvider(),
                    new ResourceLocation(StageTents.MOD_ID, "fridge"), DefaultVertexFormat.NEW_ENTITY), s -> shader = s);
        } catch (IOException e) {
            LogUtils.getLogger().warn("StageTents fridge shader unavailable; using buffered renderer", e);
        }
    }

    static boolean available() {
        if (!ENABLED || shader == null) return false;
        // Shimmer owns a separate light/bloom pipeline. Retain its supported VertexConsumer hooks.
        if (backendSupported == null) backendSupported = !ModList.get().isLoaded("shimmer");
        return backendSupported && !TentShaders.shaderPackInUse();
    }

    // Match the signed-byte NEW_ENTITY normal used by BufferBuilder, including camera rotation.
    static float normal(float value) { return BufferVertexConsumer.normalIntValue(value) / 127F; }

    long gpuBytes() { return buffer == null ? 0 : (long) mesh.quads * 4 * DefaultVertexFormat.NEW_ENTITY.getVertexSize(); }

    boolean draw(PoseStack.Pose pose, TextureAtlasSprite plain, TextureAtlasSprite decals, int light) {
        if (!available()) return false;
        RenderSystem.assertOnRenderThread();
        if (buffer == null) {
            if (staging == null) staging = new BufferBuilder(1 << 18);
            staging.begin(VertexFormat.Mode.QUADS, DefaultVertexFormat.NEW_ENTITY);
            // Zero marks ordinary products; MeshKit's full-bright marker identifies the LED strips.
            mesh.draw(new PoseStack().last(), staging, plain, decals, 0);
            VertexBuffer created = new VertexBuffer(VertexBuffer.Usage.STATIC);
            try {
                created.bind();
                created.upload(staging.end());
                buffer = created;
            } catch (RuntimeException e) {
                created.close();
                throw e;
            } finally {
                VertexBuffer.unbind();
            }
            RenderDiagnostics.add(RenderDiagnostics.FRIDGE_GPU_UPLOADS, 1);
        }
        shader.safeGetUniform("FridgePose").set(pose.pose());
        shader.safeGetUniform("FridgeNormal").set(normal(pose.normal().m10()), normal(pose.normal().m11()), normal(pose.normal().m12()));
        shader.safeGetUniform("FridgeLight").set((float) LightTexture.block(light), (float) LightTexture.sky(light));
        RenderType type = RenderType.entityCutout(InventoryMenu.BLOCK_ATLAS);
        type.setupRenderState();
        try {
            buffer.bind();
            buffer.drawWithShader(RenderSystem.getModelViewMatrix(), RenderSystem.getProjectionMatrix(), shader);
        } finally {
            VertexBuffer.unbind();
            type.clearRenderState();
        }
        RenderDiagnostics.add(RenderDiagnostics.FRIDGE_GPU_DRAWS, 1);
        return true;
    }

    @Override
    public void close() {
        VertexBuffer old = buffer;
        buffer = null;
        if (old == null) return;
        if (RenderSystem.isOnRenderThread()) old.close();
        else RenderSystem.recordRenderCall(old::close);
    }
}

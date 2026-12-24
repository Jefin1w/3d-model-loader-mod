package dev.modelmod;

import com.mojang.blaze3d.platform.NativeImage;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.math.Axis;
import net.fabricmc.fabric.api.client.rendering.v1.level.LevelRenderContext;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.rendertype.RenderType;
import net.minecraft.client.renderer.rendertype.RenderTypes;
import net.minecraft.client.renderer.texture.DynamicTexture;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.core.BlockPos;
import net.minecraft.resources.Identifier;
import net.minecraft.util.LightCoordsUtil;
import net.minecraft.world.phys.Vec3;
import java.util.*;

/** The one model currently in the world, plus its transform. */
public class PlacedModel {
    public static PlacedModel current;
    private static int textureCounter;

    public Vec3 pos;
    public float yaw, pitch, roll, size = 2; // size = longest side in blocks
    public boolean frozen, grabbed;
    private final ObjModel model;
    private final Map<ObjModel.Material, Identifier> textures = new HashMap<>();

    private PlacedModel(ObjModel model, Vec3 pos) {
        this.model = model;
        this.pos = pos;
        for (ObjModel.Material mat : model.materials.values()) {
            NativeImage image = mat.image;
            if (image == null) {
                image = new NativeImage(1, 1, false);
                image.setPixel(0, 0, 0xFFFFFFFF);
            }
            Identifier id = Identifier.fromNamespaceAndPath("modelmod", "dyn/" + textureCounter++);
            Minecraft.getInstance().getTextureManager().register(id, new DynamicTexture(id::toString, image));
            textures.put(mat, id);
        }
    }

    /** Must run on the client thread. */
    public static void place(ObjModel model) {
        Minecraft mc = Minecraft.getInstance();
        if (mc.player == null) return;
        remove();
        Vec3 look = Vec3.directionFromRotation(0, mc.player.getYRot());
        current = new PlacedModel(model, mc.player.position().add(look.scale(3)));
    }

    public static void remove() {
        if (current == null) return;
        current.textures.values().forEach(Minecraft.getInstance().getTextureManager()::release);
        current = null;
    }

    public float height() {
        float longest = Math.max(model.maxX - model.minX,
                Math.max(model.maxY - model.minY, model.maxZ - model.minZ));
        return (model.maxY - model.minY) * size / Math.max(longest, 1e-6f);
    }

    public void render(LevelRenderContext ctx) {
        PoseStack stack = ctx.poseStack();
        Vec3 cam = ctx.levelState().cameraRenderState.pos;
        float longest = Math.max(model.maxX - model.minX,
                Math.max(model.maxY - model.minY, model.maxZ - model.minZ));
        float scale = size / Math.max(longest, 1e-6f);
        float half = height() / 2;
        int light = LightCoordsUtil.getLightCoords(Minecraft.getInstance().level, BlockPos.containing(pos.x, pos.y + half, pos.z));

        stack.pushPose();
        // pos is the bottom center; rotate around the middle of the model
        stack.translate(pos.x - cam.x, pos.y - cam.y + half, pos.z - cam.z);
        stack.mulPose(new org.joml.Matrix4f()
                .rotateY((float) Math.toRadians(yaw))
                .rotateX((float) Math.toRadians(pitch))
                .rotateZ((float) Math.toRadians(roll)));
        stack.scale(scale, scale, scale);
        stack.translate(-(model.minX + model.maxX) / 2, -(model.minY + model.maxY) / 2,
                -(model.minZ + model.maxZ) / 2);
        for (ObjModel.Material mat : model.materials.values()) {
            if (mat.triangles.isEmpty()) continue;
            RenderType type = RenderTypes.entityCutout(textures.get(mat));
            ctx.submitNodeCollector().submitCustomGeometry(stack, type, (pose, out) -> {
                for (ObjModel.Vertex[] t : mat.triangles) {
                    // this render type draws quads, so repeat the last corner
                    for (int i = 0; i < 4; i++) {
                        ObjModel.Vertex v = t[Math.min(i, 2)];
                        out.addVertex(pose, v.x(), v.y(), v.z())
                                .setColor(mat.r, mat.g, mat.b, 255)
                                .setUv(v.u(), v.v())
                                .setOverlay(OverlayTexture.NO_OVERLAY)
                                .setLight(light)
                                .setNormal(pose, v.nx(), v.ny(), v.nz());
                    }
                }
            });
        }
        stack.popPose();
    }
}

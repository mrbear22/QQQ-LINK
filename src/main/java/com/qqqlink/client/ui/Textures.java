package com.qqqlink.client.ui;

import com.mojang.blaze3d.systems.RenderSystem;
import com.qqqlink.QqqLink;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.texture.NativeImage;
import net.minecraft.client.texture.NativeImageBackedTexture;
import net.minecraft.util.Identifier;

import java.io.InputStream;
import java.util.HashMap;
import java.util.Map;

/**
 * Brand images of the QQQ-LINK screens. Vanilla only loads mod assets through Fabric API's resource
 * loader, which QQQ-LINK does not require, so the PNGs are read from the mod jar and registered as
 * dynamic textures. A missing or broken image is skipped; the screens still work without it.
 */
public final class Textures {
    public record Tex(Identifier id, int width, int height) {}

    public static final String BACKGROUND = "background";
    public static final String LOGO = "logo";
    public static final String HORNS_LEFT = "horns_left";
    public static final String HORNS_RIGHT = "horns_right";

    private static final Map<String, Tex> LOADED = new HashMap<>();

    private Textures() {}

    /** Returns the texture, loading it on first use (render thread only); null when unavailable. */
    public static Tex get(String name) {
        if (LOADED.containsKey(name)) return LOADED.get(name);
        Tex tex = null;
        String path = "/assets/" + QqqLink.MOD_ID + "/textures/gui/" + name + ".png";
        try (InputStream in = Textures.class.getResourceAsStream(path)) {
            if (in != null) {
                NativeImage image = NativeImage.read(in);
                NativeImageBackedTexture texture = new NativeImageBackedTexture(image);
                // The photo background is scaled smoothly; pixel art stays crisp.
                if (name.equals(BACKGROUND)) texture.setFilter(true, false);
                Identifier id = Identifier.of(QqqLink.MOD_ID, "dynamic/" + name);
                MinecraftClient.getInstance().getTextureManager().registerTexture(id, texture);
                tex = new Tex(id, image.getWidth(), image.getHeight());
            }
        } catch (Exception e) {
            QqqLink.LOG.warn("Could not load {}", path, e);
        }
        LOADED.put(name, tex);
        return tex;
    }

    /** Draws the whole texture scaled into the given rectangle, with alpha blending. */
    public static boolean draw(DrawContext ctx, String name, int x, int y, int w, int h) {
        Tex tex = get(name);
        if (tex == null) return false;
        RenderSystem.enableBlend();
        RenderSystem.defaultBlendFunc();
        ctx.drawTexture(tex.id(), x, y, w, h, 0, 0, tex.width(), tex.height(), tex.width(), tex.height());
        RenderSystem.disableBlend();
        return true;
    }

    /** Draws the texture so it covers the rectangle, cropping the overflow (CSS background-size: cover). */
    public static boolean cover(DrawContext ctx, String name, int x, int y, int w, int h) {
        Tex tex = get(name);
        if (tex == null) return false;
        double scale = Math.max((double) w / tex.width(), (double) h / tex.height());
        int rw = (int) Math.ceil(w / scale), rh = (int) Math.ceil(h / scale);
        int u = (tex.width() - rw) / 2, v = (tex.height() - rh) / 2;
        ctx.drawTexture(tex.id(), x, y, w, h, u, v, rw, rh, tex.width(), tex.height());
        return true;
    }
}

package com.qqqlink.client.ui;

import net.minecraft.client.MinecraftClient;
import net.minecraft.client.font.TextRenderer;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.gui.widget.ButtonWidget;
import net.minecraft.text.Text;

/** Wooden button in the QQQ brand style, with keyboard focus and narration from ButtonWidget. */
public class QButton extends ButtonWidget {
    public enum Style { PRIMARY, SECONDARY, DANGER }

    private final Style style;
    private float hover;
    private long lastFrame = System.currentTimeMillis();

    public QButton(int x, int y, int width, int height, Text message, Style style, PressAction onPress) {
        super(x, y, width, height, message, onPress, DEFAULT_NARRATION_SUPPLIER);
        this.style = style;
    }

    @Override
    protected void renderWidget(DrawContext ctx, int mouseX, int mouseY, float delta) {
        long now = System.currentTimeMillis();
        float dt = Math.min(0.1f, (now - lastFrame) / 1000f);
        lastFrame = now;
        boolean hot = active && (isHovered() || isFocused());
        hover += (hot ? 1 : -1) * dt * 8f;
        hover = Math.max(0, Math.min(1, hover));

        // Launcher "До гри" button: a wooden block with a darker edge underneath that lifts on hover.
        int face, faceHot, edge, text, textHot;
        switch (style) {
            case PRIMARY -> { face = 0xFF8B4513; faceHot = 0xFFA0522D; edge = 0xFF4B2D0B; text = 0xFFF0E6D6; textHot = Theme.GOLD; }
            case DANGER -> { face = 0xFFB3261E; faceHot = 0xFFCF3A2F; edge = 0xFF6B1410; text = 0xFFFDF0E8; textHot = 0xFFFFFFFF; }
            default -> { face = 0xFFF4E4BA; faceHot = 0xFFFDFBDF; edge = 0xFF7B674F; text = Theme.TEXT; textHot = Theme.ACCENT; }
        }
        if (!active) {
            face = 0xFF6B6259;
            faceHot = face;
            edge = 0xFF4A433D;
            text = 0xFFA39A90;
            textHot = text;
        }
        int x = getX(), y = getY(), w = getWidth(), h = getHeight();
        int lift = Math.round(hover);
        int ft = y - lift, fb = y + h - 3 - lift;
        ctx.fill(x, ft + 2, x + w, y + h, edge);
        ctx.fill(x, ft, x + w, fb, Theme.lerpColor(hover, face, faceHot));
        ctx.drawBorder(x, ft, w, fb - ft, edge);
        ctx.fill(x + 1, ft + 1, x + w - 1, ft + 2, 0x30FFFFFF);
        if (isFocused() && active) ctx.drawBorder(x - 1, ft - 1, w + 2, y + h - ft + 2, Theme.GOLD);

        TextRenderer tr = MinecraftClient.getInstance().textRenderer;
        String label = tr.trimToWidth(getMessage().getString(), w - 8);
        int tw = tr.getWidth(label);
        int ty = ft + (fb - ft - 8) / 2 + 1;
        ctx.drawText(tr, label, x + (w - tw) / 2, ty, Theme.lerpColor(hover, text, textHot), style != Style.SECONDARY && active);
    }
}

package com.qqqlink.client.ui;

import net.minecraft.client.MinecraftClient;
import net.minecraft.client.font.TextRenderer;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.gui.widget.ButtonWidget;
import net.minecraft.text.Text;

/** Flat, dark button in the QQQ-LINK style, with keyboard focus and narration from ButtonWidget. */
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

        int accent = switch (style) {
            case PRIMARY -> Theme.NEW;
            case SECONDARY -> 0xFF8A919B;
            case DANGER -> Theme.REMOVED;
        };
        int x = getX(), y = getY(), w = getWidth(), h = getHeight();
        int base = style == Style.PRIMARY ? 0xFF1E3A28 : 0xFF1A1E25;
        int hi = style == Style.PRIMARY ? 0xFF2A5537 : (style == Style.DANGER ? 0xFF4A2026 : 0xFF2A303A);
        int bg = active ? Theme.lerpColor(hover, base, hi) : 0xFF16191E;
        ctx.fill(x, y, x + w, y + h, bg);
        ctx.fill(x, y, x + w, y + 1, active ? Theme.withAlpha(accent, (int) (0x50 + 0x60 * hover)) : 0x20FFFFFF);
        ctx.fill(x, y + h - 1, x + w, y + h, 0x40000000);
        ctx.drawBorder(x, y, w, h, active ? Theme.lerpColor(hover, 0xFF2E343E, accent) : 0xFF23272E);

        TextRenderer tr = MinecraftClient.getInstance().textRenderer;
        int color = !active ? Theme.TEXT_FAINT : (style == Style.PRIMARY ? Theme.lerpColor(hover, 0xFFBFEFCB, 0xFFFFFFFF) : Theme.lerpColor(hover, Theme.TEXT_DIM, Theme.TEXT));
        String label = tr.trimToWidth(getMessage().getString(), w - 8);
        int tw = tr.getWidth(label);
        ctx.drawText(tr, label, x + (w - tw) / 2, y + (h - 8) / 2, color, style == Style.PRIMARY && active);
    }
}

package com.qqqlink.client.ui;

import com.qqqlink.core.Change;
import net.minecraft.client.font.TextRenderer;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.item.ItemStack;
import net.minecraft.item.Items;
import net.minecraft.text.Text;
import net.minecraft.util.math.MathHelper;

/** Colours and small drawing helpers shared by the QQQ-LINK screens. */
public final class Theme {
    public static final int TEXT = 0xFFE8E6E3;
    public static final int TEXT_DIM = 0xFF9AA0A6;
    public static final int TEXT_FAINT = 0xFF676D76;
    public static final int ACCENT = 0xFFE6B450;
    public static final int ACCENT_DARK = 0xFF8A6A2A;

    public static final int PANEL = 0xD0101318;
    public static final int PANEL_BORDER = 0xFF2A303A;
    public static final int PANEL_HIGHLIGHT = 0x14FFFFFF;
    public static final int ROW_HOVER = 0x1AFFFFFF;
    public static final int TRACK = 0xFF1C2028;

    public static final int NEW = 0xFF5BD17A;
    public static final int UPDATED = 0xFF5AA9F5;
    public static final int REMOVED = 0xFFE5636B;
    public static final int CONFIG = 0xFFB48CF0;
    public static final int CONFLICT = 0xFFF0A040;
    public static final int ERROR = 0xFFE5636B;
    public static final int OK = 0xFF5BD17A;

    private Theme() {}

    public static int color(Change.Category c) {
        return switch (c) {
            case NEW -> NEW;
            case UPDATED -> UPDATED;
            case REMOVED -> REMOVED;
            case CONFIGURATION -> CONFIG;
            case CONFLICT -> CONFLICT;
        };
    }

    public static String glyph(Change.Category c) {
        return switch (c) {
            case NEW -> "+";
            case UPDATED -> "↑";
            case REMOVED -> "✕";
            case CONFIGURATION -> "⚙";
            case CONFLICT -> "!";
        };
    }

    public static ItemStack icon(Change.Category c) {
        return switch (c) {
            case NEW -> new ItemStack(Items.EMERALD);
            case UPDATED -> new ItemStack(Items.EXPERIENCE_BOTTLE);
            case REMOVED -> new ItemStack(Items.BARRIER);
            case CONFIGURATION -> new ItemStack(Items.COMPARATOR);
            case CONFLICT -> new ItemStack(Items.TNT);
        };
    }

    public static String key(Change.Category c) {
        return switch (c) {
            case NEW -> "new";
            case UPDATED -> "updated";
            case REMOVED -> "removed";
            case CONFIGURATION -> "configuration";
            case CONFLICT -> "conflicts";
        };
    }

    /** Multiplies the alpha of an ARGB colour. */
    public static int alpha(int argb, float alpha) {
        int a = (int) (((argb >>> 24) & 0xFF) * MathHelper.clamp(alpha, 0f, 1f));
        return (a << 24) | (argb & 0xFFFFFF);
    }

    public static int withAlpha(int rgb, int alpha) { return (alpha << 24) | (rgb & 0xFFFFFF); }

    public static int lerpColor(float t, int a, int b) {
        t = MathHelper.clamp(t, 0f, 1f);
        int aa = a >>> 24, ar = (a >> 16) & 0xFF, ag = (a >> 8) & 0xFF, ab = a & 0xFF;
        int ba = b >>> 24, br = (b >> 16) & 0xFF, bg = (b >> 8) & 0xFF, bb = b & 0xFF;
        return ((int) (aa + (ba - aa) * t) << 24) | ((int) (ar + (br - ar) * t) << 16) | ((int) (ag + (bg - ag) * t) << 8) | (int) (ab + (bb - ab) * t);
    }

    /** A panel with a 1px border and a faint top highlight. */
    public static void panel(DrawContext ctx, int x, int y, int w, int h) {
        ctx.fill(x, y, x + w, y + h, PANEL);
        ctx.fill(x, y, x + w, y + 1, PANEL_HIGHLIGHT);
        ctx.drawBorder(x - 1, y - 1, w + 2, h + 2, PANEL_BORDER);
    }

    /** A progress bar; {@code fraction} in [0,1]. A moving sheen marks an active bar. */
    public static void bar(DrawContext ctx, int x, int y, int w, int h, double fraction, int color, boolean active) {
        ctx.fill(x, y, x + w, y + h, TRACK);
        int filled = (int) Math.round(w * MathHelper.clamp(fraction, 0, 1));
        if (filled > 0) {
            ctx.fillGradient(x, y, x + filled, y + h, color, darken(color, 0.72f));
            ctx.fill(x, y, x + filled, y + 1, 0x30FFFFFF);
            if (active && filled > 8) {
                long t = System.currentTimeMillis() % 1600L;
                int sx = x + (int) ((filled + 40) * (t / 1600.0)) - 20;
                int a = Math.max(x, sx), b = Math.min(x + filled, sx + 20);
                if (b > a) ctx.fill(a, y, b, y + h, 0x22FFFFFF);
            }
        }
        ctx.drawBorder(x - 1, y - 1, w + 2, h + 2, 0xFF262B34);
    }

    public static int darken(int argb, float f) {
        int r = (int) (((argb >> 16) & 0xFF) * f), g = (int) (((argb >> 8) & 0xFF) * f), b = (int) ((argb & 0xFF) * f);
        return (argb & 0xFF000000) | (r << 16) | (g << 8) | b;
    }

    /** Small rounded-looking badge with a glyph, used in list rows. */
    public static void badge(DrawContext ctx, TextRenderer tr, int x, int y, int size, int color, String glyph) {
        ctx.fill(x + 1, y, x + size - 1, y + size, withAlpha(color, 0x38));
        ctx.fill(x, y + 1, x + size, y + size - 1, withAlpha(color, 0x38));
        ctx.drawBorder(x, y, size, size, withAlpha(color, 0x90));
        int gw = tr.getWidth(glyph);
        ctx.drawText(tr, glyph, x + (size - gw) / 2 + 1, y + (size - 8) / 2, color, false);
    }

    /** Text with extra letter spacing, for small caps-style labels. */
    public static int spaced(DrawContext ctx, TextRenderer tr, String s, int x, int y, int color, int spacing) {
        int cx = x;
        for (int i = 0; i < s.length(); ) {
            int cp = s.codePointAt(i);
            String ch = new String(Character.toChars(cp));
            ctx.drawText(tr, ch, cx, y, color, false);
            cx += tr.getWidth(ch) + spacing;
            i += Character.charCount(cp);
        }
        return cx - x - spacing;
    }

    public static int spacedWidth(TextRenderer tr, String s, int spacing) {
        int w = 0;
        int count = 0;
        for (int i = 0; i < s.length(); ) {
            int cp = s.codePointAt(i);
            w += tr.getWidth(new String(Character.toChars(cp)));
            count++;
            i += Character.charCount(cp);
        }
        return w + Math.max(0, count - 1) * spacing;
    }

    /** Draws {@code text} scaled by an integer factor. */
    public static void scaled(DrawContext ctx, TextRenderer tr, Text text, int x, int y, float scale, int color, boolean shadow) {
        ctx.getMatrices().push();
        ctx.getMatrices().translate(x, y, 0);
        ctx.getMatrices().scale(scale, scale, 1);
        ctx.drawText(tr, text, 0, 0, color, shadow);
        ctx.getMatrices().pop();
    }

    /** Rotating dot spinner. */
    public static void spinner(DrawContext ctx, int cx, int cy, int radius, int color) {
        long t = System.currentTimeMillis();
        int dots = 8;
        double head = (t % 1000L) / 1000.0 * dots;
        for (int i = 0; i < dots; i++) {
            double ang = Math.PI * 2 * i / dots - Math.PI / 2;
            int x = cx + (int) Math.round(Math.cos(ang) * radius);
            int y = cy + (int) Math.round(Math.sin(ang) * radius);
            double dist = (head - i + dots) % dots;
            float a = (float) Math.max(0.15, 1.0 - dist / dots);
            ctx.fill(x - 1, y - 1, x + 2, y + 2, alpha(color, a));
        }
    }

    public static String bytes(long b) {
        if (b < 1024) return b + " B";
        if (b < 1024 * 1024) return String.format("%.1f KB", b / 1024.0);
        if (b < 1024L * 1024 * 1024) return String.format("%.1f MB", b / (1024.0 * 1024));
        return String.format("%.2f GB", b / (1024.0 * 1024 * 1024));
    }

    public static float easeOut(float t) {
        t = MathHelper.clamp(t, 0f, 1f);
        return 1f - (1f - t) * (1f - t) * (1f - t);
    }
}

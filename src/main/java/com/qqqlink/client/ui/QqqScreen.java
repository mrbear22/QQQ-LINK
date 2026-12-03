package com.qqqlink.client.ui;

import com.qqqlink.client.Gate;
import com.qqqlink.core.ChangeReport;
import com.qqqlink.sync.SyncController;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.gui.screen.Screen;
import net.minecraft.item.ItemStack;
import net.minecraft.text.OrderedText;
import net.minecraft.text.Style;
import net.minecraft.text.Text;
import net.minecraft.util.Formatting;
import net.minecraft.util.Identifier;

import java.util.ArrayList;
import java.util.List;

/**
 * Shared frame of the QQQ-LINK screens: tiled deepslate background, header with branding and pack
 * versions, a footer for buttons, and routing between screens when the controller's phase changes.
 */
public abstract class QqqScreen extends Screen {
    private static final Identifier BACKGROUND = Identifier.ofVanilla("textures/block/deepslate_tiles.png");
    protected static final int HEADER_H = 46;
    protected static final int FOOTER_H = 34;

    protected final SyncController controller = SyncController.get();
    private final long openedAt = System.currentTimeMillis();
    private SyncController.Phase lastPhase;

    protected QqqScreen() {
        super(Tr.t("title"));
    }

    @Override
    protected void init() {
        lastPhase = controller.phase();
    }

    // ------------------------------------------------------------------ layout helpers

    protected int contentWidth() { return Math.min(width - 24, 600); }

    protected int left() { return (width - contentWidth()) / 2; }

    protected int right() { return left() + contentWidth(); }

    protected int bodyTop() { return HEADER_H + 6; }

    protected int bodyBottom() { return height - FOOTER_H; }

    protected int footerY() { return height - FOOTER_H + 8; }

    /** Adds buttons right-aligned in the footer, in the given order from right to left. */
    protected void footerButtons(QButton... buttons) {
        int x = right();
        for (QButton b : buttons) {
            x -= b.getWidth();
            b.setPosition(x, footerY());
            addDrawableChild(b);
            x -= 6;
        }
    }

    protected QButton button(Text label, QButton.Style style, int w, Runnable action) {
        int width = Math.max(w, textRenderer.getWidth(label) + 20);
        return new QButton(0, 0, width, 20, label, style, b -> action.run());
    }

    protected void quitGame() {
        controller.requestCancel();
        if (client != null) client.scheduleStop();
    }

    // ------------------------------------------------------------------ routing

    @Override
    public void tick() {
        super.tick();
        SyncController.Phase p = controller.phase();
        if (p == SyncController.Phase.PASSED) {
            Gate.pass(client);
            return;
        }
        boolean progress = p == SyncController.Phase.STAGING || p == SyncController.Phase.STAGE_FAILED
                || p == SyncController.Phase.READY_TO_RESTART;
        if (progress && !(this instanceof ProgressScreen)) {
            client.setScreen(new ProgressScreen());
        } else if (!progress && !(this instanceof SyncScreen)) {
            client.setScreen(new SyncScreen());
        } else if (p != lastPhase) {
            lastPhase = p;
            clearAndInit();
            onPhaseChanged(p);
        }
    }

    protected void onPhaseChanged(SyncController.Phase phase) {}

    @Override public boolean shouldCloseOnEsc() { return false; }

    @Override public boolean shouldPause() { return false; }

    // ------------------------------------------------------------------ rendering

    @Override
    public void renderBackground(DrawContext ctx, int mouseX, int mouseY, float delta) {
        float drift = (System.currentTimeMillis() % 64_000L) / 2000f;
        ctx.setShaderColor(0.16f, 0.17f, 0.20f, 1f);
        Screen.renderBackgroundTexture(ctx, BACKGROUND, 0, 0, drift, drift * 0.5f, width, height);
        ctx.setShaderColor(1f, 1f, 1f, 1f);
        ctx.fillGradient(0, 0, width, height / 3, 0xC0000000, 0x30000000);
        ctx.fillGradient(0, height / 3, width, height, 0x30000000, 0xD0000000);
        ctx.fill(0, 0, width, HEADER_H, 0x50000000);
        ctx.fill(0, HEADER_H, width, HEADER_H + 1, 0x60000000);
    }

    @Override
    public void render(DrawContext ctx, int mouseX, int mouseY, float delta) {
        super.render(ctx, mouseX, mouseY, delta);
        drawHeader(ctx);
        drawBody(ctx, mouseX, mouseY, delta);
        float appear = Theme.easeOut((System.currentTimeMillis() - openedAt) / 280f);
        if (appear < 1f) ctx.fill(0, 0, width, height, Theme.alpha(0xFF000000, 1f - appear));
    }

    protected abstract void drawBody(DrawContext ctx, int mouseX, int mouseY, float delta);

    private void drawHeader(DrawContext ctx) {
        int x = left();
        Text logo = Text.literal("QQQ-LINK").setStyle(Style.EMPTY.withBold(true));
        Theme.scaled(ctx, textRenderer, logo, x + 1, 9, 2f, 0xFF3A2A0C, false);
        Theme.scaled(ctx, textRenderer, logo, x, 8, 2f, Theme.ACCENT, false);
        Theme.spaced(ctx, textRenderer, Tr.t("subtitle").getString(), x, 29, Theme.TEXT_DIM, 1);

        // Gradient separator under the header.
        int sepY = HEADER_H - 4;
        int w = contentWidth();
        int segments = 48;
        for (int i = 0; i < segments; i++) {
            int x0 = x + w * i / segments, x1 = x + w * (i + 1) / segments;
            float a = 1f - (float) i / segments;
            ctx.fill(x0, sepY, x1, sepY + 1, Theme.alpha(Theme.ACCENT, a * a * 0.8f));
        }

        ChangeReport report = controller.report();
        String installed = controller.installedPackVersion();
        int r = right();
        if (report != null) {
            String name = textRenderer.trimToWidth(report.pack.name(), w / 2);
            ctx.drawText(textRenderer, name, r - textRenderer.getWidth(name), 9, Theme.TEXT, false);
        }
        Text cur = Tr.t("version.installed", installed == null ? Tr.t("version.none") : Text.literal(installed).formatted(Formatting.WHITE));
        Text tgt = Tr.t("version.latest", report == null ? Text.literal("…") : Text.literal(report.pack.versionId()).setStyle(Style.EMPTY.withColor(Theme.ACCENT & 0xFFFFFF)));
        int tgtW = textRenderer.getWidth(tgt);
        ctx.drawText(textRenderer, tgt, r - tgtW, 22, Theme.TEXT_DIM, false);
        String arrow = "  →  ";
        int aw = textRenderer.getWidth(arrow);
        ctx.drawText(textRenderer, arrow, r - tgtW - aw, 22, Theme.TEXT_FAINT, false);
        ctx.drawText(textRenderer, cur, r - tgtW - aw - textRenderer.getWidth(cur), 22, Theme.TEXT_DIM, false);
    }

    /** A centred panel with an icon, a title and wrapped body text; returns the panel's bottom. */
    protected int drawMessagePanel(DrawContext ctx, ItemStack icon, Text title, int titleColor, List<Text> body, boolean spinner) {
        int w = Math.min(contentWidth(), 380);
        int x = (width - w) / 2;
        List<OrderedText> lines = new ArrayList<>();
        for (Text t : body) {
            if (t == null) continue;
            lines.addAll(textRenderer.wrapLines(t, w - 24));
            lines.add(OrderedText.EMPTY);
        }
        if (!lines.isEmpty()) lines.remove(lines.size() - 1);
        int h = 44 + lines.size() * 10 + 8;
        int y = Math.max(bodyTop() + 4, (bodyTop() + bodyBottom()) / 2 - h / 2);
        Theme.panel(ctx, x, y, w, h);
        ctx.fill(x, y, x + 2, y + h, titleColor);
        if (spinner) {
            Theme.spinner(ctx, x + 22, y + 21, 7, Theme.ACCENT);
        } else if (icon != null) {
            ctx.drawItem(icon, x + 14, y + 13);
        }
        ctx.drawText(textRenderer, title, x + 40, y + 17, titleColor, true);
        int ly = y + 40;
        for (OrderedText line : lines) {
            ctx.drawText(textRenderer, line, x + 14, ly, Theme.TEXT_DIM, false);
            ly += 10;
        }
        return y + h;
    }
}

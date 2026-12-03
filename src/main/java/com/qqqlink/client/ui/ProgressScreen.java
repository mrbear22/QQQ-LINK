package com.qqqlink.client.ui;

import com.qqqlink.QqqLink;
import com.qqqlink.core.Stager;
import com.qqqlink.sync.StagingProgress;
import com.qqqlink.sync.SyncController;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.item.ItemStack;
import net.minecraft.item.Items;
import net.minecraft.text.OrderedText;
import net.minecraft.text.Text;

import java.util.ArrayList;
import java.util.List;

/** Download / verification progress, the "ready to install" countdown, and staging failures. */
public final class ProgressScreen extends QqqScreen {
    private static final int AUTO_CLOSE_SECONDS = 8;

    private double shownFraction;
    private long lastFrame = System.currentTimeMillis();
    private long readySince = -1;
    private boolean installing;
    private String launchError;

    @Override
    protected void init() {
        super.init();
        switch (controller.phase()) {
            case STAGING -> footerButtons(button(Tr.t("button.cancel"), QButton.Style.DANGER, 80, this::quitGame));
            case READY_TO_RESTART -> footerButtons(
                    button(Tr.t("button.install_now"), QButton.Style.PRIMARY, 130, this::install));
            case STAGE_FAILED -> footerButtons(
                    button(Tr.t("button.retry"), QButton.Style.PRIMARY, 90, () -> {
                        controller.backToReview();
                        controller.confirm();
                    }),
                    button(Tr.t("button.back"), QButton.Style.SECONDARY, 80, controller::backToReview),
                    button(Tr.t("button.quit"), QButton.Style.SECONDARY, 70, this::quitGame));
            default -> { }
        }
    }

    @Override
    protected void onPhaseChanged(SyncController.Phase phase) {
        if (phase == SyncController.Phase.READY_TO_RESTART) readySince = System.currentTimeMillis();
    }

    @Override
    public void tick() {
        super.tick();
        if (controller.phase() == SyncController.Phase.READY_TO_RESTART && !installing && launchError == null) {
            if (readySince < 0) readySince = System.currentTimeMillis();
            if (System.currentTimeMillis() - readySince >= AUTO_CLOSE_SECONDS * 1000L) install();
        }
    }

    private void install() {
        if (installing) return;
        installing = true;
        try {
            controller.launchUpdater();
            client.scheduleStop();
        } catch (Exception e) {
            QqqLink.LOG.error("Could not start the updater", e);
            launchError = e.getMessage() == null ? e.toString() : e.getMessage();
            installing = false;
        }
    }

    @Override
    protected void drawBody(DrawContext ctx, int mouseX, int mouseY, float delta) {
        StagingProgress p = controller.progress();
        switch (controller.phase()) {
            case STAGING -> { if (p != null) drawProgress(ctx, p); }
            case READY_TO_RESTART -> {
                List<Text> body = new ArrayList<>();
                body.add(Tr.t("ready.body", p == null ? 0 : p.filesTotal()));
                body.add(Tr.t("ready.next"));
                if (launchError != null) {
                    body.add(Tr.t("ready.launch_failed", launchError).withColor(Theme.ERROR & 0xFFFFFF));
                } else {
                    long left = Math.max(0, AUTO_CLOSE_SECONDS - (System.currentTimeMillis() - Math.max(readySince, 0)) / 1000);
                    body.add(Tr.t("ready.countdown", left).withColor(Theme.ACCENT & 0xFFFFFF));
                }
                drawMessagePanel(ctx, new ItemStack(Items.EMERALD), Tr.t("ready.title"), Theme.OK, body, false);
            }
            case STAGE_FAILED -> {
                List<Text> body = new ArrayList<>();
                body.add(Text.literal(String.valueOf(controller.error())).withColor(Theme.TEXT & 0xFFFFFF));
                body.add(Tr.t("failed.body"));
                drawMessagePanel(ctx, new ItemStack(Items.BARRIER), Tr.t("failed.title"), Theme.ERROR, body, false);
            }
            default -> { }
        }
    }

    private void drawProgress(DrawContext ctx, StagingProgress p) {
        long now = System.currentTimeMillis();
        float dt = Math.min(0.1f, (now - lastFrame) / 1000f);
        lastFrame = now;
        double actual = p.fraction();
        // Smoothing only: the bar converges on the real value and never runs ahead of it.
        shownFraction += (actual - shownFraction) * Math.min(1.0, dt * 10);
        if (shownFraction > actual) shownFraction = actual;

        int w = Math.min(contentWidth(), 460);
        int x = (width - w) / 2;
        int y = bodyTop() + 6;
        int h = bodyBottom() - y - 6;
        Theme.panel(ctx, x, y, w, h);
        ctx.fill(x, y, x + 2, y + h, Theme.ACCENT);
        int ix = x + 14;
        int iw = w - 28;
        int cy = y + 12;

        Stager.Phase phase = p.phase();
        Text title = Tr.t("progress.phase." + phase.name().toLowerCase());
        Theme.spinner(ctx, ix + 5, cy + 4, 5, Theme.ACCENT);
        ctx.drawText(textRenderer, title, ix + 18, cy, Theme.TEXT, true);
        String pct = Math.round(actual * 100) + "%";
        ctx.drawText(textRenderer, pct, ix + iw - textRenderer.getWidth(pct), cy, Theme.ACCENT, false);
        cy += 14;
        Theme.bar(ctx, ix, cy, iw, 8, shownFraction, Theme.ACCENT, true);
        cy += 16;

        int remaining = Math.max(0, p.filesTotal() - p.filesDone());
        ctx.drawText(textRenderer, Tr.t("progress.files", p.filesDone(), p.filesTotal(), remaining), ix, cy, Theme.TEXT_DIM, false);
        cy += 11;
        double speed = p.speed();
        Text bytes = speed > 1024 && phase == Stager.Phase.DOWNLOADING
                ? Tr.t("progress.bytes_speed", Theme.bytes(p.bytesDone()), Theme.bytes(p.bytesTotal()), Theme.bytes((long) speed))
                : Tr.t("progress.bytes", Theme.bytes(p.bytesDone()), Theme.bytes(p.bytesTotal()));
        ctx.drawText(textRenderer, bytes, ix, cy, Theme.TEXT_DIM, false);
        cy += 16;

        // Files being processed right now, each with its own bar.
        Theme.spaced(ctx, textRenderer, Tr.t("progress.current").getString(), ix, cy, Theme.TEXT_FAINT, 1);
        cy += 12;
        List<StagingProgress.Active> active = p.active();
        int maxRows = Math.max(1, (y + h - cy - 30) / 18);
        if (active.isEmpty()) {
            String cur = p.currentFile();
            ctx.drawText(textRenderer, textRenderer.trimToWidth(cur.isEmpty() ? "…" : cur, iw), ix, cy, Theme.TEXT, false);
            cy += 18;
        }
        for (int i = 0; i < Math.min(active.size(), maxRows); i++) {
            StagingProgress.Active a = active.get(i);
            String name = a.path().substring(a.path().lastIndexOf('/') + 1);
            String size = Theme.bytes(a.done()) + " / " + Theme.bytes(a.size());
            int sw = textRenderer.getWidth(size);
            ctx.drawText(textRenderer, textRenderer.trimToWidth(name, iw - sw - 8), ix, cy, Theme.TEXT, false);
            ctx.drawText(textRenderer, size, ix + iw - sw, cy, Theme.TEXT_FAINT, false);
            Theme.bar(ctx, ix, cy + 10, iw, 3, a.size() <= 0 ? 0 : (double) a.done() / a.size(), Theme.UPDATED, false);
            cy += 18;
        }

        List<String> messages = p.messages();
        if (!messages.isEmpty()) {
            int my = y + h - 12 - Math.min(messages.size(), 2) * 10;
            for (String m : messages.subList(Math.max(0, messages.size() - 2), messages.size())) {
                for (OrderedText line : textRenderer.wrapLines(Text.literal(m), iw)) {
                    ctx.drawText(textRenderer, line, ix, my, Theme.ERROR, false);
                    my += 10;
                }
            }
        }
    }
}

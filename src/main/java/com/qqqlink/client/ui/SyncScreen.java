package com.qqqlink.client.ui;

import com.qqqlink.QqqLink;
import com.qqqlink.core.Change;
import com.qqqlink.core.ChangeReport;
import com.qqqlink.core.PackFile;
import com.qqqlink.sync.SyncController;
import com.qqqlink.updater.Installer;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.item.ItemStack;
import net.minecraft.item.Items;
import net.minecraft.text.OrderedText;
import net.minecraft.text.Text;
import net.minecraft.util.math.MathHelper;
import org.lwjgl.glfw.GLFW;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * The synchronization screen: shown instead of the title screen until the instance is in sync.
 * Covers checking, check errors, the change review, and pending/blocked installations.
 */
public final class SyncScreen extends QqqScreen {
    private static final int CHIP_H = 26;
    private static final int HEADER_ROW_H = 16;
    private static final int ROW_H = 20;
    private static final int DETAIL_LINE_H = 10;

    private record Row(Change.Category category, Change change, int count) {
        boolean isHeader() { return change == null; }
    }

    private record Hit(int x0, int y0, int x1, int y1, Runnable action) {
        boolean contains(double x, double y) { return x >= x0 && x < x1 && y >= y0 && y < y1; }
    }

    private Change.Category filter;
    private final Set<Change> expanded = Collections.newSetFromMap(new IdentityHashMap<>());
    private final Map<Change, Float> expandAnim = new IdentityHashMap<>();
    private final Map<Change, CachedLines> detailCache = new IdentityHashMap<>();
    private final List<Hit> hits = new ArrayList<>();
    private List<Row> rows = List.of();
    private ChangeReport rowsFor;
    private int rowsChangeCount = -1;
    private double scroll;
    private double scrollTarget;
    private int listX, listY, listW, listH, contentH;
    private int footerTextRight;
    private long lastFrame = System.currentTimeMillis();
    private String actionError;

    @Override
    protected void init() {
        super.init();
        SyncController.Phase phase = controller.phase();
        List<QButton> buttons = new ArrayList<>();
        switch (phase) {
            case CHECKING, UPDATER_BUSY -> buttons.add(button(Tr.t("button.quit"), QButton.Style.SECONDARY, 80, this::quitGame));
            case CHECK_FAILED -> {
                buttons.add(button(Tr.t("button.retry"), QButton.Style.PRIMARY, 90, controller::retryCheck));
                buttons.add(button(Tr.t("button.offline"), QButton.Style.SECONDARY, 90, controller::continueWithoutSync));
                buttons.add(button(Tr.t("button.quit"), QButton.Style.SECONDARY, 70, this::quitGame));
            }
            case REVIEW -> {
                buttons.add(button(Tr.t("button.sync"), QButton.Style.PRIMARY, 120, controller::confirm));
                buttons.add(button(Tr.t("button.cancel"), QButton.Style.DANGER, 80, this::quitGame));
                if (controller.escapeAllowed()) buttons.add(button(Tr.t("button.offline"), QButton.Style.SECONDARY, 90, controller::continueWithoutSync));
            }
            case PENDING_INSTALL -> {
                buttons.add(button(Tr.t("button.install_now"), QButton.Style.PRIMARY, 120, this::installNow));
                buttons.add(button(Tr.t("button.quit"), QButton.Style.SECONDARY, 70, this::quitGame));
                if (controller.escapeAllowed()) buttons.add(button(Tr.t("button.offline"), QButton.Style.SECONDARY, 90, controller::continueWithoutSync));
            }
            default -> { }
        }
        footerButtons(buttons.toArray(new QButton[0]));
        int minX = right();
        for (QButton b : buttons) minX = Math.min(minX, b.getX());
        footerTextRight = minX - 8;
    }

    private void installNow() {
        try {
            controller.launchUpdater();
            client.scheduleStop();
        } catch (Exception e) {
            QqqLink.LOG.error("Could not start the updater", e);
            actionError = e.getMessage();
        }
    }

    // ------------------------------------------------------------------ rendering

    @Override
    protected void drawBody(DrawContext ctx, int mouseX, int mouseY, float delta) {
        hits.clear();
        switch (controller.phase()) {
            case CHECKING -> drawMessagePanel(ctx, null, Tr.t("checking.title"), Theme.ACCENT,
                    List.of(Tr.t("checking.body"), Text.literal("github.com/mrbear22/qqq-craft").withColor(Theme.TEXT_FAINT & 0xFFFFFF)), true);
            case CHECK_FAILED -> drawMessagePanel(ctx, new ItemStack(Items.BARRIER), Tr.t("check_failed.title"), Theme.ERROR,
                    List.of(Text.literal(String.valueOf(controller.error())).withColor(Theme.TEXT & 0xFFFFFF), Tr.t("check_failed.body")), false);
            case UPDATER_BUSY -> drawMessagePanel(ctx, new ItemStack(Items.CLOCK), Tr.t("busy.title"), Theme.ACCENT,
                    List.of(Tr.t("busy.body")), false);
            case PENDING_INSTALL -> {
                List<Text> body = new ArrayList<>();
                body.add(Tr.t("pending.body"));
                if (controller.escapeAllowed()) body.add(Tr.t("pending.escape"));
                if (actionError != null) body.add(Text.literal(actionError).withColor(Theme.ERROR & 0xFFFFFF));
                drawMessagePanel(ctx, new ItemStack(Items.CHEST), Tr.t("pending.title"), Theme.ACCENT, body, false);
            }
            case REVIEW -> drawReview(ctx, mouseX, mouseY);
            default -> { }
        }
    }

    private void drawReview(DrawContext ctx, int mouseX, int mouseY) {
        ChangeReport report = controller.report();
        if (report == null) return;
        long now = System.currentTimeMillis();
        float dt = Math.min(0.1f, (now - lastFrame) / 1000f);
        lastFrame = now;

        int x = left();
        int w = contentWidth();
        int y = bodyTop();

        // Banners
        for (Map.Entry<Integer, Text> banner : banners()) {
            List<OrderedText> lines = textRenderer.wrapLines(banner.getValue(), w - 16);
            if (lines.size() > 3) {
                // Long messages (paths in exceptions) are cut; the full text is in the game log.
                lines = new ArrayList<>(lines.subList(0, 3));
                lines.set(2, Text.literal(textRenderer.trimToWidth(orderedToString(lines.get(2)), w - 28) + "…").asOrderedText());
            }
            int h = lines.size() * 10 + 6;
            ctx.fill(x, y + 1, x + w + 1, y + h + 2, Theme.PANEL_SHADOW);
            ctx.fill(x, y, x + w, y + h, Theme.PAPER_BRIGHT);
            ctx.fill(x, y, x + w, y + h, Theme.withAlpha(banner.getKey(), 0x18));
            ctx.drawBorder(x, y, w, h, Theme.withAlpha(banner.getKey(), 0xA0));
            int ly = y + 4;
            for (OrderedText line : lines) {
                ctx.drawText(textRenderer, line, x + 8, ly, Theme.TEXT, false);
                ly += 10;
            }
            y += h + 4;
        }

        // Summary chips (also filters)
        Map<Change.Category, Integer> counts = report.counts();
        Change.Category[] cats = Change.Category.values();
        int gap = 4;
        int chipW = (w - gap * (cats.length - 1)) / cats.length;
        for (int i = 0; i < cats.length; i++) {
            Change.Category c = cats[i];
            int cx = x + i * (chipW + gap);
            boolean hover = mouseX >= cx && mouseX < cx + chipW && mouseY >= y && mouseY < y + CHIP_H;
            boolean selected = filter == c;
            int count = counts.get(c);
            int color = Theme.color(c);
            ctx.fill(cx, y + 2, cx + chipW + 1, y + CHIP_H + 2, Theme.PANEL_SHADOW);
            ctx.fillGradient(cx, y, cx + chipW, y + CHIP_H, hover ? Theme.PAPER_BRIGHT : Theme.PAPER_TOP, hover ? Theme.PAPER_TOP : Theme.PAPER_BOTTOM);
            if (selected) ctx.fill(cx, y, cx + chipW, y + CHIP_H, Theme.withAlpha(color, 0x22));
            ctx.drawBorder(cx, y, chipW, CHIP_H, selected ? color : (hover ? Theme.ACCENT : Theme.PANEL_BORDER));
            if (selected) ctx.drawBorder(cx + 1, y + 1, chipW - 2, CHIP_H - 2, Theme.withAlpha(color, 0x80));
            ctx.drawItem(Theme.icon(c), cx + 6, y + 5);
            ctx.drawText(textRenderer, Integer.toString(count), cx + 26, y + 4, count > 0 ? color : Theme.TEXT_FAINT, false);
            String label = textRenderer.trimToWidth(Tr.t("category.short." + Theme.key(c)).getString(), chipW - 30);
            ctx.drawText(textRenderer, label, cx + 26, y + 14, count > 0 ? Theme.TEXT_DIM : Theme.TEXT_FAINT, false);
            hits.add(new Hit(cx, y, cx + chipW, y + CHIP_H, () -> {
                filter = filter == c ? null : c;
                scrollTarget = 0;
                rowsFor = null;
            }));
        }
        y += CHIP_H + 6;

        // Change list
        listX = x;
        listY = y;
        listW = w;
        listH = Math.max(30, bodyBottom() - y - 2);
        rebuildRowsIfNeeded(report);
        Theme.panel(ctx, listX, listY, listW, listH);

        contentH = 0;
        for (Row r : rows) contentH += rowHeight(r, dt);
        double maxScroll = Math.max(0, contentH - listH + 4);
        scrollTarget = MathHelper.clamp(scrollTarget, 0, maxScroll);
        scroll += (scrollTarget - scroll) * Math.min(1.0, dt * 14);
        if (Math.abs(scrollTarget - scroll) < 0.5) scroll = scrollTarget;

        ctx.enableScissor(listX, listY, listX + listW, listY + listH);
        int ry = listY + 2 - (int) Math.round(scroll);
        boolean mouseInList = mouseX >= listX && mouseX < listX + listW && mouseY >= listY && mouseY < listY + listH;
        if (rows.isEmpty()) {
            Text empty = Tr.t("list.empty");
            ctx.drawText(textRenderer, empty, listX + (listW - textRenderer.getWidth(empty)) / 2, listY + listH / 2 - 4, Theme.TEXT_FAINT, false);
        }
        for (Row r : rows) {
            int h = rowHeight(r, 0);
            if (ry + h >= listY && ry <= listY + listH) {
                if (r.isHeader()) drawHeaderRow(ctx, r, ry);
                else drawItemRow(ctx, r.change, ry, h, mouseInList && mouseY >= ry && mouseY < ry + h, mouseX, mouseY);
            }
            ry += h;
        }
        ctx.disableScissor();

        if (contentH > listH) {
            int trackX = listX + listW - 3;
            int thumbH = Math.max(14, (int) ((long) listH * listH / contentH));
            int thumbY = listY + (int) ((listH - thumbH) * (scroll / Math.max(1, maxScroll)));
            ctx.fill(trackX - 1, listY + 2, trackX + 2, listY + listH - 2, 0x26A57C55);
            ctx.fillGradient(trackX - 1, thumbY, trackX + 2, thumbY + thumbH, Theme.LINE, Theme.ACCENT);
        }

        // Footer summary
        String summary = Tr.t("summary.footer", Theme.bytes(report.downloadBytes()), report.upToDate, report.preserved).getString();
        summary = textRenderer.trimToWidth(summary, Math.max(0, footerTextRight - left()));
        ctx.drawText(textRenderer, summary, left(), footerY() + 6, Theme.LIGHT_DIM, false);
    }

    private List<Map.Entry<Integer, Text>> banners() {
        List<Map.Entry<Integer, Text>> list = new ArrayList<>();
        Installer.Result prev = controller.previousResult();
        if (prev != null && prev.status() == Installer.Status.FAILED) {
            list.add(Map.entry(Theme.ERROR, Tr.t("banner.previous_failed", prev.message())));
        }
        if (controller.newConflictsFound()) list.add(Map.entry(Theme.CONFLICT, Tr.t("banner.new_conflicts")));
        if (controller.compatibilityWarning() != null) list.add(Map.entry(Theme.CONFLICT, Text.literal(controller.compatibilityWarning())));
        if (controller.escapeAllowed()) list.add(Map.entry(Theme.LINE, Tr.t("banner.escape")));
        if (actionError != null) list.add(Map.entry(Theme.ERROR, Text.literal(actionError)));
        return list;
    }

    private static String orderedToString(OrderedText text) {
        StringBuilder sb = new StringBuilder();
        text.accept((index, style, codePoint) -> {
            sb.appendCodePoint(codePoint);
            return true;
        });
        return sb.toString();
    }

    private void rebuildRowsIfNeeded(ChangeReport report) {
        if (rowsFor == report && rowsChangeCount == report.changes.size()) return;
        rowsFor = report;
        rowsChangeCount = report.changes.size();
        List<Row> list = new ArrayList<>();
        for (Change.Category c : Change.Category.values()) {
            if (filter != null && filter != c) continue;
            List<Change> items = new ArrayList<>(report.of(c));
            if (items.isEmpty()) continue;
            items.sort(Comparator.comparing((Change ch) -> ch.displayName.toLowerCase()).thenComparing(ch -> ch.path));
            list.add(new Row(c, null, items.size()));
            for (Change ch : items) list.add(new Row(c, ch, 0));
        }
        rows = list;
    }

    private int rowHeight(Row r, float dt) {
        if (r.isHeader()) return HEADER_ROW_H;
        float target = expanded.contains(r.change) ? 1f : 0f;
        float a = expandAnim.getOrDefault(r.change, 0f);
        if (dt > 0 && a != target) {
            a += (target - a) * Math.min(1f, dt * 16f);
            if (Math.abs(target - a) < 0.02f) a = target;
            expandAnim.put(r.change, a);
        }
        return ROW_H + Math.round(a * expandedExtra(r.change));
    }

    private int expandedExtra(Change c) {
        return wrappedDetails(c).size() * DETAIL_LINE_H + (c.isConflict() ? 20 : 0) + 6;
    }

    /** Detail lines wrapped to the row width (cached per change and width). */
    private List<OrderedText> wrappedDetails(Change c) {
        int width = Math.max(60, listW - 2 - 6 - 34 - 8 - 6);
        CachedLines cached = detailCache.get(c);
        if (cached == null || cached.width != width) {
            List<OrderedText> lines = new ArrayList<>();
            for (Text t : details(c)) lines.addAll(textRenderer.wrapLines(t, width));
            cached = new CachedLines(width, lines);
            detailCache.put(c, cached);
        }
        return cached.lines;
    }

    private record CachedLines(int width, List<OrderedText> lines) {}

    private void drawHeaderRow(DrawContext ctx, Row r, int y) {
        int color = Theme.color(r.category);
        int x = listX + 8;
        ctx.drawText(textRenderer, Theme.glyph(r.category), x, y + 5, color, false);
        int lw = Theme.spaced(ctx, textRenderer, Tr.t("category." + Theme.key(r.category)).getString(), x + 12, y + 5, color, 1);
        String count = "· " + r.count;
        ctx.drawText(textRenderer, count, x + 18 + lw, y + 5, Theme.TEXT_FAINT, false);
        int lineX = x + 24 + lw + textRenderer.getWidth(count);
        ctx.fill(lineX, y + 9, listX + listW - 10, y + 10, Theme.withAlpha(color, 0x40));
    }

    private void drawItemRow(DrawContext ctx, Change c, int y, int h, boolean hover, int mouseX, int mouseY) {
        int color = Theme.color(c.category);
        int x0 = listX + 2;
        int x1 = listX + listW - 6;
        boolean open = expanded.contains(c);
        if (hover || open) ctx.fill(x0, y, x1, y + h, open ? 0x0C8B4513 : Theme.ROW_HOVER);

        ctx.drawText(textRenderer, open ? "▾" : "▸", x0 + 6, y + 6, Theme.TEXT_FAINT, false);
        Theme.badge(ctx, textRenderer, x0 + 16, y + 4, 12, color, Theme.glyph(c.category));

        int actionW = Math.min(110, listW / 4);
        int versionW = Math.min(170, listW / 3);
        int nameX = x0 + 34;
        int versionX = x1 - actionW - versionW;
        int nameW = versionX - nameX - 6;

        ctx.drawText(textRenderer, textRenderer.trimToWidth(c.displayName, nameW), nameX, y + 6, Theme.TEXT, false);
        String versions = versionText(c);
        if (!versions.isEmpty()) {
            ctx.drawText(textRenderer, textRenderer.trimToWidth(versions, versionW - 4), versionX, y + 6, Theme.TEXT_DIM, false);
        }
        String action = actionLabel(c).getString();
        action = textRenderer.trimToWidth(action, actionW - 4);
        ctx.drawText(textRenderer, action, x1 - 6 - textRenderer.getWidth(action), y + 6, color, false);

        hits.add(new Hit(x0, Math.max(y, listY), x1, Math.min(y + ROW_H, listY + listH), () -> {
            if (!expanded.remove(c)) expanded.add(c);
        }));

        if (h > ROW_H) {
            int dy = y + ROW_H;
            for (OrderedText line : wrappedDetails(c)) {
                if (dy + DETAIL_LINE_H > y + h) break;
                ctx.drawText(textRenderer, line, nameX, dy, Theme.TEXT_DIM, false);
                dy += DETAIL_LINE_H;
            }
            if (c.isConflict() && dy + 18 <= y + h) {
                int bx = nameX;
                String replace = switch (c.kind) {
                    case CONFLICT_EDITED -> "conflict.restore";
                    case CONFLICT_EXTRA -> "conflict.remove";
                    default -> "conflict.replace";
                };
                bx = toggle(ctx, bx, dy + 3, Tr.t(replace), c.resolution == Change.Resolution.REPLACE, Theme.UPDATED, mouseX, mouseY,
                        () -> c.resolution = Change.Resolution.REPLACE);
                toggle(ctx, bx + 6, dy + 3, Tr.t("conflict.keep"), c.resolution == Change.Resolution.KEEP, Theme.CONFLICT, mouseX, mouseY,
                        () -> c.resolution = Change.Resolution.KEEP);
            }
        }
    }

    private int toggle(DrawContext ctx, int x, int y, Text label, boolean selected, int color, int mouseX, int mouseY, Runnable action) {
        int w = textRenderer.getWidth(label) + 18;
        int h = 14;
        boolean hover = mouseX >= x && mouseX < x + w && mouseY >= y && mouseY < y + h;
        ctx.fill(x, y, x + w, y + h, selected ? Theme.withAlpha(color, 0x2A) : (hover ? Theme.PAPER_BRIGHT : Theme.PAPER_TOP));
        ctx.drawBorder(x, y, w, h, selected ? color : (hover ? Theme.ACCENT : Theme.LINE));
        ctx.fill(x + 4, y + 5, x + 8, y + 9, selected ? color : Theme.LINE);
        ctx.drawText(textRenderer, label, x + 12, y + 3, selected ? Theme.TEXT : Theme.TEXT_DIM, false);
        if (y >= listY && y + h <= listY + listH) hits.add(new Hit(x, y, x + w, y + h, action));
        return x + w;
    }

    private static String versionText(Change c) {
        String cur = c.currentVersion;
        String tgt = c.targetVersion;
        if (c.category == Change.Category.REMOVED) return cur == null ? "" : cur;
        if (cur != null && tgt != null) return cur.equals(tgt) ? tgt : cur + " → " + tgt;
        if (tgt != null) return "→ " + tgt;
        return cur == null ? "" : cur;
    }

    private static Text actionLabel(Change c) {
        boolean config = PackFile.isConfigLike(c.path);
        return switch (c.kind) {
            case INSTALL -> Tr.t(config ? "action.create" : "action.install");
            case REPLACE -> Tr.t(config ? "action.overwrite" : "action.update");
            case REMOVE -> Tr.t("action.remove");
            case RELEASE -> Tr.t("action.release");
            case MERGE -> Tr.t("action.merge");
            case CONFLICT_EXTRA -> Tr.t(c.resolution == Change.Resolution.REPLACE ? "action.remove" : "action.conflict_keep");
            case CONFLICT_EDITED -> Tr.t(c.resolution == Change.Resolution.REPLACE ? "action.restore" : "action.conflict_keep");
            case CONFLICT_UNMANAGED, CONFLICT_MODIFIED, CONFLICT_DUPLICATE ->
                    Tr.t(c.resolution == Change.Resolution.REPLACE ? "action.conflict_replace" : "action.conflict_keep");
        };
    }

    private static List<Text> details(Change c) {
        List<Text> lines = new ArrayList<>();
        lines.add(Tr.t("detail.path", c.path));
        if (c.oldPath != null && !c.oldPath.equals(c.path)) {
            lines.add(Tr.t(c.kind == Change.Kind.CONFLICT_DUPLICATE ? "detail.your_copy" : "detail.replaces", c.oldPath));
        }
        if (c.target != null) {
            Text source = Tr.t(switch (c.target.source()) {
                case DOWNLOAD -> "detail.source.cdn";
                case OVERRIDE -> "detail.source.archive";
                case GENERATED -> "detail.source.generated";
            });
            lines.add(Tr.t("detail.size", Theme.bytes(c.target.size()), source));
            lines.add(Tr.t("detail.hash", c.target.sha512().substring(0, 24) + "…"));
        }
        lines.add(Tr.t("reason." + c.kind.name().toLowerCase()));
        if (c.isConflict()) lines.add(Tr.t(c.kind == Change.Kind.CONFLICT_EXTRA ? "reason.conflict_extra_choice" : "reason.conflict_choice"));
        return lines;
    }

    // ------------------------------------------------------------------ input

    @Override
    public boolean mouseClicked(double mouseX, double mouseY, int button) {
        if (super.mouseClicked(mouseX, mouseY, button)) return true;
        if (button != 0 || controller.phase() != SyncController.Phase.REVIEW) return false;
        for (int i = hits.size() - 1; i >= 0; i--) {
            Hit hit = hits.get(i);
            if (hit.contains(mouseX, mouseY)) {
                hit.action.run();
                return true;
            }
        }
        return false;
    }

    @Override
    public boolean mouseScrolled(double mouseX, double mouseY, double horizontal, double vertical) {
        if (controller.phase() == SyncController.Phase.REVIEW) {
            scrollTarget -= vertical * 30;
            return true;
        }
        return super.mouseScrolled(mouseX, mouseY, horizontal, vertical);
    }

    @Override
    public boolean keyPressed(int keyCode, int scanCode, int modifiers) {
        if (controller.phase() == SyncController.Phase.REVIEW) {
            switch (keyCode) {
                case GLFW.GLFW_KEY_DOWN -> { scrollTarget += 20; return true; }
                case GLFW.GLFW_KEY_UP -> { scrollTarget -= 20; return true; }
                case GLFW.GLFW_KEY_PAGE_DOWN -> { scrollTarget += listH - 20; return true; }
                case GLFW.GLFW_KEY_PAGE_UP -> { scrollTarget -= listH - 20; return true; }
                case GLFW.GLFW_KEY_HOME -> { scrollTarget = 0; return true; }
                case GLFW.GLFW_KEY_END -> { scrollTarget = Double.MAX_VALUE; return true; }
                default -> { }
            }
        }
        return super.keyPressed(keyCode, scanCode, modifiers);
    }

    @Override
    protected void onPhaseChanged(SyncController.Phase phase) {
        actionError = null;
        rowsFor = null;
    }
}

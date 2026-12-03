package com.qqqlink.devtools;

import com.qqqlink.client.ui.QqqScreen;
import com.qqqlink.sync.SyncController;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.gui.screen.Screen;
import net.minecraft.client.util.ScreenshotRecorder;

/**
 * Development-only harness (not part of the release jar): saves screenshots of every QQQ-LINK
 * screen state and, with -Dqqqlink.dev.autoplay=true, clicks through the review and confirms.
 */
public final class DevDriver {
    private static final boolean AUTOPLAY = Boolean.getBoolean("qqqlink.dev.autoplay");
    private static String state = "";
    private static int frames;
    private static int shots;
    private static boolean titleShot;

    private DevDriver() {}

    public static void frame(MinecraftClient client) {
        Screen screen = client.currentScreen;
        SyncController c = SyncController.get();
        if (!(screen instanceof QqqScreen)) {
            if (c.isPassed() && screen != null && !titleShot && client.getOverlay() == null) {
                if (++frames > 120) {
                    titleShot = true;
                    shot(client, "passed-" + screen.getClass().getSimpleName());
                    System.out.println("[QQQ-LINK devtools] gate passed, now showing " + screen.getClass().getName());
                    if (Boolean.getBoolean("qqqlink.dev.quitAfterPass")) client.scheduleStop();
                }
            }
            return;
        }
        if (client.getOverlay() != null) return;
        String key = screen.getClass().getSimpleName() + "-" + c.phase();
        if (!key.equals(state)) {
            state = key;
            frames = 0;
        }
        frames++;
        if (frames == 60) shot(client, key);
        if (c.phase() == SyncController.Phase.STAGING && frames % 900 == 0 && frames <= 3600) shot(client, key + "-" + frames);
        if (!AUTOPLAY || c.phase() != SyncController.Phase.REVIEW) return;

        int left = intField(screen, "listX");
        int listY = intField(screen, "listY");
        if (listY == 0) return;
        int contentW = Math.min(screen.width - 24, 600);
        int chipW = (contentW - 16) / 5;
        int chipsY = listY - 6 - 13;
        int firstRowY = listY + 2 + 16 + 10;
        switch (frames) {
            case 70 -> click(screen, left + 4 * (chipW + 4) + 10, chipsY);   // CONFLICTS filter
            case 80 -> click(screen, left + 60, firstRowY);                  // expand first conflict
            case 140 -> shot(client, key + "-conflicts-filtered");
            case 150 -> click(screen, left + 4 * (chipW + 4) + 10, chipsY);  // clear filter
            case 160 -> click(screen, left + 60, firstRowY);                 // expand first row
            case 220 -> shot(client, key + "-expanded");
            case 240 -> c.confirm();
            default -> { }
        }
    }

    private static int intField(Object o, String name) {
        try {
            java.lang.reflect.Field f = o.getClass().getDeclaredField(name);
            f.setAccessible(true);
            return f.getInt(o);
        } catch (ReflectiveOperationException e) {
            return 0;
        }
    }

    private static void click(Screen screen, int x, int y) {
        screen.mouseClicked(x, y, 0);
    }

    private static void shot(MinecraftClient client, String name) {
        String file = String.format("qqq-%02d-%s.png", ++shots, name);
        ScreenshotRecorder.saveScreenshot(client.runDirectory, file, client.getFramebuffer(), t -> System.out.println("[QQQ-LINK devtools] " + t.getString()));
    }
}

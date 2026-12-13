package com.qqqlink.client;

import com.qqqlink.client.ui.QqqScreen;
import com.qqqlink.client.ui.SyncScreen;
import com.qqqlink.client.ui.Tr;
import com.qqqlink.sync.SyncController;
import com.qqqlink.updater.Installer;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.gui.screen.DisconnectedScreen;
import net.minecraft.client.gui.screen.Screen;
import net.minecraft.client.gui.screen.TitleScreen;
import net.minecraft.client.toast.SystemToast;
import net.minecraft.text.Text;

/**
 * Keeps the player on the QQQ-LINK screens until the instance is synchronized. Every screen the
 * game wants to show in the meantime (title screen, onboarding, a Quick Play connection) is
 * remembered and shown once the gate opens.
 */
public final class Gate {
    private static Screen deferredScreen;
    private static Runnable deferredQuickPlay;
    private static boolean announced;
    private static boolean appliedAnnounced;

    private Gate() {}

    /** Called for every {@code MinecraftClient.setScreen}; returns the screen to actually show. */
    public static Screen intercept(MinecraftClient client, Screen requested) {
        if (requested instanceof QqqScreen) return requested;
        if (requested instanceof DisconnectedScreen) SyncController.get().recheck();
        if (SyncController.get().isPassed()) return requested;
        Screen wanted = requested == null && client.world == null ? new TitleScreen(true) : requested;
        if (wanted != null) deferredScreen = wanted;
        if (client.currentScreen instanceof QqqScreen current) return current;
        return new SyncScreen();
    }

    /** Returns true when Quick Play must wait for the gate; {@code resume} runs it later. */
    public static boolean deferQuickPlay(Runnable resume) {
        if (SyncController.get().isPassed()) return false;
        deferredQuickPlay = resume;
        return true;
    }

    /** Opens the gate: show what the game wanted to show, resume Quick Play. */
    public static void pass(MinecraftClient client) {
        Screen next = deferredScreen != null ? deferredScreen : new TitleScreen(true);
        deferredScreen = null;
        client.setScreen(next);
        Runnable quickPlay = deferredQuickPlay;
        deferredQuickPlay = null;
        if (quickPlay != null) quickPlay.run();
        announce(client);
    }

    private static void announce(MinecraftClient client) {
        if (SyncController.get().takeResourcePacksChanged()) client.reloadResources();
        Installer.Result applied = SyncController.get().appliedInGame();
        if (applied != null && !appliedAnnounced) {
            appliedAnnounced = true;
            announced = true;
            client.getToastManager().add(SystemToast.create(client, SystemToast.Type.PERIODIC_NOTIFICATION,
                    Text.literal("QQQ-LINK"), Tr.t("toast.applied", applied.installed() + applied.removed())));
            return;
        }
        if (announced) return;
        announced = true;
        Installer.Result result = SyncController.get().lastResultAnyway();
        if (result != null && result.status() == Installer.Status.SUCCESS && !result.packVersion().isEmpty()) {
            SystemToast.add(client.getToastManager(), SystemToast.Type.PERIODIC_NOTIFICATION,
                    Text.literal("QQQ-LINK"), Tr.t("toast.installed", result.packVersion()));
        }
    }
}

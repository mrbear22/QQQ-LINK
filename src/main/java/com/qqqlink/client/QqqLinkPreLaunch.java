package com.qqqlink.client;

import com.qqqlink.sync.SyncController;
import net.fabricmc.loader.api.entrypoint.PreLaunchEntrypoint;

/**
 * Earliest point a mod can run: after Fabric Loader discovered all mods, before Minecraft starts.
 * Mod jars are already open at this point, so nothing is replaced here: the check starts in the
 * background, and installation happens in a separate process after the game exits.
 */
public final class QqqLinkPreLaunch implements PreLaunchEntrypoint {
    @Override
    public void onPreLaunch() {
        SyncController.get().start();
    }
}

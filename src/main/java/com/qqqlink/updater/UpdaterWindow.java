package com.qqqlink.updater;

import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

/**
 * A tiny status window for the updater process, so the player can see that the installation is
 * running and when it is finished. Purely optional: without a display (or without java.desktop)
 * everything still works and the result is reported in-game on the next launch.
 */
abstract class UpdaterWindow {
    abstract void status(String message, int percent);

    abstract void finish(Installer.Result result);

    abstract void close();

    abstract void awaitClosed();

    static UpdaterWindow open() {
        try {
            if (Boolean.getBoolean("qqqlink.headless")) return new Headless();
            Class<?> cls = Class.forName("com.qqqlink.updater.SwingUpdaterWindow");
            return (UpdaterWindow) cls.getDeclaredConstructor().newInstance();
        } catch (Throwable t) {
            System.out.println("No updater window (" + t + ")");
            return new Headless();
        }
    }

    static final class Headless extends UpdaterWindow {
        @Override void status(String message, int percent) { System.out.println(message); }

        @Override void finish(Installer.Result result) {}

        @Override void close() {}

        @Override void awaitClosed() {}
    }

    static void awaitQuietly(CountDownLatch latch, long seconds) {
        try {
            latch.await(seconds, TimeUnit.SECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }
}

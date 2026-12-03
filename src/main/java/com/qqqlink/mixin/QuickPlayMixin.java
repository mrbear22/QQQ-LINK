package com.qqqlink.mixin;

import com.qqqlink.client.Gate;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.QuickPlay;
import net.minecraft.client.RunArgs;
import net.minecraft.client.gui.screen.TitleScreen;
import net.minecraft.client.realms.RealmsClient;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Launchers can start the game straight into a world or server; that waits for the gate too. */
@Mixin(QuickPlay.class)
abstract class QuickPlayMixin {
    @Inject(method = "startQuickPlay", at = @At("HEAD"), cancellable = true)
    private static void qqqlink$deferQuickPlay(MinecraftClient client, RunArgs.QuickPlay quickPlay, RealmsClient realmsClient, CallbackInfo ci) {
        if (Gate.deferQuickPlay(() -> QuickPlay.startQuickPlay(client, quickPlay, realmsClient))) {
            ci.cancel();
            client.setScreen(new TitleScreen(true));
        }
    }
}

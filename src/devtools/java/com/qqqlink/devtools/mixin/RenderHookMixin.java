package com.qqqlink.devtools.mixin;

import com.qqqlink.devtools.DevDriver;

import net.minecraft.client.MinecraftClient;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(MinecraftClient.class)
abstract class RenderHookMixin {
    @Inject(method = "render", at = @At("TAIL"))
    private void qqqlinkDev$afterFrame(boolean tick, CallbackInfo ci) {
        DevDriver.frame((MinecraftClient) (Object) this);
    }
}

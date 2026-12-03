package com.qqqlink.mixin;

import com.qqqlink.client.Gate;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.gui.screen.Screen;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.ModifyVariable;

@Mixin(MinecraftClient.class)
abstract class MinecraftClientMixin {
    @ModifyVariable(method = "setScreen", at = @At("HEAD"), argsOnly = true)
    private Screen qqqlink$gateScreen(Screen screen) {
        return Gate.intercept((MinecraftClient) (Object) this, screen);
    }
}

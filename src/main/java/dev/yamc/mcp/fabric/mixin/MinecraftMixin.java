package dev.yamc.mcp.fabric.mixin;

//? if fabric {
/*import dev.yamc.mcp.client.ClientEvents;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.Screen;
import org.jetbrains.annotations.Nullable;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

// Screen open/close events for Fabric (NeoForge has ScreenEvent.Opening/Closing): compares the
// current screen after setScreen (on Minecraft; on Gui since 26.2) with the last one reported.
//? if >=26.2 {
/^@Mixin(net.minecraft.client.gui.Gui.class)
abstract class MinecraftMixin {
    @Shadow @Nullable private Screen screen;
^///?} else {
@Mixin(Minecraft.class)
abstract class MinecraftMixin {
    @Shadow @Nullable public Screen screen;
//?}

    // Closing a screen grabs the mouse, which calls setScreen(null) again inside the first call. Comparing with the last
    // screen reported, rather than the one before this call, reports each change once however the calls are nested.
    @Unique private Screen yamcmcp$reported;

    @Inject(method = "setScreen", at = @At("TAIL"))
    private void yamcmcp$afterSetScreen(Screen next, CallbackInfo ci) {
        Screen before = yamcmcp$reported, now = screen;
        if (before == now) return;
        yamcmcp$reported = now;
        if (before != null) ClientEvents.screenClosing(before);
        if (now != null) ClientEvents.screenOpening(now);
    }
}
*///?}

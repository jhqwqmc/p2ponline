package cn.gtemc.p2ponline.adapter.mixin;

import cn.gtemc.p2ponline.adapter.NativeScreen;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.Renderable;
import net.minecraft.client.gui.components.events.GuiEventListener;
import net.minecraft.client.gui.narration.NarratableEntry;
import net.minecraft.client.gui.screens.Screen;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(value = Screen.class, priority = 1100, remap = false)
abstract class ScreenMixin {
    @Unique
    private Button p2ponline$entry;

    @Shadow
    protected abstract <T extends GuiEventListener & Renderable & NarratableEntry> T addRenderableWidget(T widget);

    @Inject(method = {"init(II)V", "resize(II)V"}, at = @At("TAIL"))
    private void p2ponline$addLauncher(CallbackInfo ci) {
        Button previous = p2ponline$entry;
        p2ponline$entry = NativeScreen.launcher((Screen) (Object) this, previous);
        if (p2ponline$entry != null && p2ponline$entry != previous) {
            addRenderableWidget(p2ponline$entry);
        }
    }
}

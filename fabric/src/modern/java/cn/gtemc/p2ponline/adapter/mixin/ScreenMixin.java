package cn.gtemc.p2ponline.adapter.mixin;

import cn.gtemc.p2ponline.adapter.NativeScreen;
import net.minecraft.class_364;
import net.minecraft.class_4068;
import net.minecraft.class_4185;
import net.minecraft.class_437;
import net.minecraft.class_6379;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(value = class_437.class, priority = 1100, remap = false)
abstract class ScreenMixin {
    @Unique
    private class_4185 p2ponline$entry;

    @Shadow
    protected abstract <T extends class_364 & class_4068 & class_6379> T method_37063(T widget);

    // A resize can reuse widgets or call init. Both methods lost the client parameter in 1.21.11
    @Inject(method = {
            "method_25423(Lnet/minecraft/class_310;II)V",
            "method_25410(Lnet/minecraft/class_310;II)V",
            "method_25423(II)V",
            "method_25410(II)V"
    }, at = @At("TAIL"))
    private void p2ponline$addLauncher(CallbackInfo ci) {
        class_437 screen = (class_437) (Object) this;
        class_4185 previous = p2ponline$entry;
        p2ponline$entry = NativeScreen.launcher(screen, screen.field_22789, screen.field_22790,
                screen.method_25396(), previous);
        if (p2ponline$entry != null && p2ponline$entry != previous) {
            method_37063(p2ponline$entry);
        }
    }
}

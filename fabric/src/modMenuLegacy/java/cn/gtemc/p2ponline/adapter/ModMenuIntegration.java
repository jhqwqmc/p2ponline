package cn.gtemc.p2ponline.adapter;

import io.github.prospector.modmenu.api.ModMenuApi;
import net.minecraft.class_437;

import java.util.Optional;
import java.util.function.Function;
import java.util.function.Supplier;

// Mod Menu 1.14 through 1.16 delegates to the original Function hook
@SuppressWarnings("deprecation")
public final class ModMenuIntegration implements ModMenuApi {
    @Override
    public String getModId() {
        return "p2ponline";
    }

    @Override
    public Function<class_437, NativeScreen> getConfigScreenFactory() {
        return NativeScreen::settings;
    }

    @Override
    public Optional<Supplier<class_437>> getConfigScreen(class_437 parent) {
        return Optional.of(() -> NativeScreen.settings(parent));
    }
}

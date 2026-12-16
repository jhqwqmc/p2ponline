package cn.gtemc.p2ponline.adapter;

import net.neoforged.fml.ModContainer;
import net.neoforged.neoforge.client.ConfigScreenHandler.ConfigScreenFactory;

final class SettingsFactory {
    private SettingsFactory() {
    }

    static void register(ModContainer container) {
        container.registerExtensionPoint(ConfigScreenFactory.class,
                () -> new ConfigScreenFactory((minecraft, parent) -> NativeScreen.settings(parent)));
    }
}

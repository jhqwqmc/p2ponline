package cn.gtemc.p2ponline.adapter;

import com.terraformersmc.modmenu.api.ConfigScreenFactory;
import com.terraformersmc.modmenu.api.ModMenuApi;

public final class ModMenuIntegration implements ModMenuApi {
    @Override
    public ConfigScreenFactory<NativeScreen> getModConfigScreenFactory() {
        return NativeScreen::settings;
    }
}

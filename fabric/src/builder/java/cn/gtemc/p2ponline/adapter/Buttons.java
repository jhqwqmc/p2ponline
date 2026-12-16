package cn.gtemc.p2ponline.adapter;

import net.minecraft.class_2561;
import net.minecraft.class_4185;

final class Buttons {
    private Buttons() {
    }

    static class_2561 text(String value) {
        return class_2561.method_43470(value);
    }

    static class_4185 create(int x, int y, int width, int height, String label, Runnable action) {
        return class_4185.method_46430(text(label), button -> action.run())
                .method_46434(x, y, width, height)
                .method_46431();
    }
}

package cn.gtemc.p2ponline.adapter;

import net.minecraft.class_2561;
import net.minecraft.class_2585;
import net.minecraft.class_4185;

final class Buttons {
    private Buttons() {
    }

    static class_2561 text(String value) {
        return new class_2585(value);
    }

    static class_4185 create(int x, int y, int width, int height, String label, Runnable action) {
        return new class_4185(x, y, width, height, text(label), button -> action.run());
    }
}

package cn.gtemc.p2ponline.adapter;

import cn.gtemc.p2ponline.client.MenuCanvas;
import net.minecraft.client.Minecraft;
import net.minecraft.util.ResourceLocation;
import org.lwjgl.opengl.GL11;

public abstract class HeadCanvas implements MenuCanvas {
    @Override
    public final boolean playerHead(String name, int x, int y, int size) {
        Minecraft client = Minecraft.func_71410_x();
        ResourceLocation skin = PlayerSkin.find(client, name);
        if (skin == null) return false;

        // Bind through Minecraft to keep its texture cache in sync. Restore tint and blending afterward
        client.func_110434_K().func_110577_a(skin);
        GL11.glPushAttrib(GL11.GL_CURRENT_BIT | GL11.GL_COLOR_BUFFER_BIT);
        try {
            GL11.glColor4f(1, 1, 1, 1);
            GL11.glEnable(GL11.GL_BLEND);
            GL11.glBlendFunc(GL11.GL_SRC_ALPHA, GL11.GL_ONE_MINUS_SRC_ALPHA);
            skinLayer(x, y, size, 8, PlayerSkin.HEIGHT);
            skinLayer(x, y, size, 40, PlayerSkin.HEIGHT);
        } finally {
            GL11.glPopAttrib();
        }
        return true;
    }

    protected abstract void skinLayer(int x, int y, int size, int u, int textureHeight);
}

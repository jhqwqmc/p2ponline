package cn.gtemc.p2ponline.client;

public interface MenuCanvas {
    int width(String text);

    void fill(int left, int top, int right, int bottom, int argb);

    void text(String text, int x, int y, int argb);

    default boolean playerHead(String name, int x, int y, int size) {
        return false;
    }
}

package cn.gtemc.p2ponline.client;

import java.util.ArrayList;
import java.util.List;

public final class LauncherPlacement {
    public static final int WIDTH = 44;
    public static final int HEIGHT = 20;

    private static final int GAP = 4;
    private static final int PAD = 6;

    private final int screenWidth;
    private final int screenHeight;
    private final Scene scene;
    private final List<Box> widgets = new ArrayList<>();
    private Box result;
    private long score;

    public LauncherPlacement(int width, int height, Scene scene) {
        screenWidth = width;
        screenHeight = height;
        this.scene = scene;
        if (scene == Scene.TITLE) {
            // The logo and splash are drawn separately from the menu widgets
            int menuTop = height / 4 + 48;
            avoid(width / 2 - 155, 30, 340, Math.min(96, menuTop - 30 - GAP));
        }
    }

    public void avoid(int x, int y, int width, int height) {
        if (width > 0 && height > 0) {
            widgets.add(new Box(x, y, width, height));
            result = null;
        }
    }

    public int x() {
        return place().x;
    }

    public int y() {
        return place().y;
    }

    private Box findAnchor(int center) {
        Box anchor = null;
        for (Box box : widgets) {
            if (box.h < 16 || box.h > 24) continue;
            switch (scene) {
                case PAUSE:
                    // The LAN shortcut sits on the right of the last paired row
                    if (box.w >= 90 && box.w <= 104 && Math.abs(box.x - center) <= 8
                            && (anchor == null || box.y > anchor.y)) {
                        anchor = box;
                    }
                    break;
                case MULTIPLAYER:
                    if (box.w >= 90 && box.w <= 110 && box.y >= screenHeight - 82 && box.x < center
                            && (anchor == null || box.x < anchor.x)) {
                        anchor = box;
                    }
                    break;
            }
        }
        return anchor;
    }

    private void placeTitle() {
        int left = PAD;
        int right = screenWidth - WIDTH - PAD;
        int top = PAD;
        int bottom = screenHeight - HEIGHT - 16; // Version and copyright
        int middle = (screenHeight - HEIGHT) / 2;
        if (tryAt(right, top) || tryAt(left, top) || tryAt((screenWidth - WIDTH) / 2, top)
                || tryAt(left, middle) || tryAt(right, middle)) return;

        while (left <= right && top <= bottom) {
            for (int y = top; y <= bottom; y++) {
                if (tryAt(right, y)) return;
            }
            for (int x = right - 1; x >= left; x--) {
                if (tryAt(x, bottom)) return;
            }
            for (int y = bottom - 1; y >= top; y--) {
                if (tryAt(left, y)) return;
            }
            for (int x = left + 1; x < right; x++) {
                if (tryAt(x, top)) return;
            }
            left += WIDTH + GAP;
            right -= WIDTH + GAP;
            top += HEIGHT + GAP;
            bottom -= HEIGHT + GAP;
        }
    }

    private Box place() {
        if (result != null) return result;
        int center = screenWidth / 2;
        if (scene == Scene.TITLE) {
            placeTitle();
            if (result != null) return result;
        }
        Box anchor = findAnchor(center);
        if (scene == Scene.MULTIPLAYER) {
            if (anchor != null) {
                tryAt(anchor.x - WIDTH - GAP, anchor.y);
            }
            tryAt(center + 60, PAD);
            tryAt(center - 60 - WIDTH, PAD);
        } else if (anchor != null) {
            int offset = anchor.x + anchor.w - center;
            tryAt(center + offset + GAP, anchor.y);
            tryAt(center - offset - GAP - WIDTH, anchor.y);
        }
        for (int row = 0; row < 3; row++) {
            int y = PAD + row * (HEIGHT + GAP);
            for (int col = 0; col < 2; col++) {
                int x = PAD + col * (WIDTH + GAP);
                tryAt(screenWidth - x - WIDTH, y);
                tryAt(x, y);
            }
        }
        int step = HEIGHT + GAP;
        for (int y = PAD + 3 * step; y <= screenHeight - HEIGHT - PAD; y += step) {
            if (result != null && score == 0) break;
            tryAt(screenWidth - PAD - WIDTH, y);
            tryAt(PAD, y);
        }
        if (result == null) {
            result = new Box(Math.max(0, screenWidth - WIDTH), 0, WIDTH, HEIGHT);
        }
        return result;
    }

    private boolean tryAt(int x, int y) {
        if (result != null && score == 0) return true;
        if (x < 0 || y < 0 || x + WIDTH > screenWidth || y + HEIGHT > screenHeight) return false;
        int margin = scene == Scene.TITLE ? GAP : 0;
        long overlap = 0;
        for (Box b : widgets) {
            long dx = Math.min(x + WIDTH + margin, (long) b.x + b.w) - Math.max(x - margin, b.x);
            long dy = Math.min(y + HEIGHT + margin, (long) b.y + b.h) - Math.max(y - margin, b.y);
            if (dx > 0 && dy > 0) {
                overlap += dx * dy;
            }
        }
        if (result == null || overlap < score) {
            result = new Box(x, y, WIDTH, HEIGHT);
            score = overlap;
        }
        return overlap == 0;
    }

    public enum Scene {
        TITLE,
        MULTIPLAYER,
        PAUSE
    }

    private static final class Box {
        final int x;
        final int y;
        final int w;
        final int h;

        Box(int x, int y, int w, int h) {
            this.x = x;
            this.y = y;
            this.w = w;
            this.h = h;
        }
    }
}

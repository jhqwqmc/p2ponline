package cn.gtemc.p2ponline.agent;

// Only this interface and the bridge are shared with the version-specific client.
public interface Hooks {
    default boolean modified() {
        // Older releases only expose the client brand checked in premain.
        return false;
    }

    void tick(Object minecraft);
    Object launcher(Object screen, Object previous);
    void login(Object context);
    String address(String original, boolean logIps);
}

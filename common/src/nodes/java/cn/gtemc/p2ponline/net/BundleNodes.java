package cn.gtemc.p2ponline.net;

import java.io.IOException;
import java.nio.file.Path;
import java.nio.file.Paths;

public final class BundleNodes {
    public static void main(String[] args) throws IOException {
        Path output = Paths.get(args[0]);
        byte[] bytes = select(Boolean.parseBoolean(args[1]), NodeUpdates::open);
        NodeUpdates.save(output.getParent(), output.getFileName().toString(), bytes);
    }

    static byte[] select(boolean offline, NodeUpdates.Connection connection) throws IOException {
        if (!offline) {
            try {
                NodeSnapshot.Download download = NodeSnapshot.download(connection);
                System.out.println("Bundling " + download.source);
                return download.bytes;
            } catch (IOException failure) {
                NodeUpdates.checkInterrupted();
                System.err.println("Cannot refresh nodes.json: " + (failure.getCause() == null ? failure : failure.getCause()));
            }
        }
        System.out.println("Bundling an empty nodes.json");
        return new NodeSnapshot().encode();
    }
}

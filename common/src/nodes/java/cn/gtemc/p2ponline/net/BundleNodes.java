package cn.gtemc.p2ponline.net;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.nio.file.Paths;

public final class BundleNodes {
    public static void main(String[] args) throws IOException {
        Path output = Paths.get(args[0]);
        byte[] bytes = select(Paths.get(args[1]), Boolean.parseBoolean(args[2]), NodeUpdates::open, Paths.get(args[3]));
        NodeUpdates.save(output.getParent(), output.getFileName().toString(), bytes);
    }

    static byte[] select(Path cache, boolean offline, NodeUpdates.Connection connection, Path generated) throws IOException {
        if (!offline) {
            try {
                byte[] bytes = NodeSnapshot.download(connection);
                NodeSnapshot.parse(bytes);
                System.out.println("Bundling " + NodeSnapshot.URL);
                try {
                    NodeUpdates.save(cache, "nodes.json", bytes);
                } catch (IOException unavailable) {
                    NodeUpdates.checkInterrupted();
                    System.err.println("Cannot cache nodes.json: " + unavailable);
                }
                return bytes;
            } catch (IOException failure) {
                NodeUpdates.checkInterrupted();
                System.err.println("Cannot refresh nodes.json: " + (failure.getCause() == null ? failure : failure.getCause()));
            }
        }
        for (Path directory : new Path[]{cache, generated}) {
            String cached = NodeUpdates.read(directory, "nodes.json", NodeSnapshot.LIMIT);
            if (cached.isEmpty()) continue;
            try {
                byte[] bytes = cached.getBytes(StandardCharsets.UTF_8);
                NodeSnapshot.parse(bytes);
                System.out.println("Bundling " + directory.resolve("nodes.json"));
                return bytes;
            } catch (IOException invalid) {
                System.err.println("Ignoring invalid cached nodes.json");
            }
        }
        System.out.println("Bundling project node lists");
        byte[] bytes = NodeSnapshot.defaults().encode();
        NodeSnapshot.parse(bytes);
        return bytes;
    }
}

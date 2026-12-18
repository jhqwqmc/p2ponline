package cn.gtemc.p2ponline.buildlogic;

import javax.xml.parsers.DocumentBuilderFactory;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.Proxy;
import java.net.ProxySelector;
import java.net.SocketAddress;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.regex.Pattern;

import static java.nio.charset.StandardCharsets.UTF_8;
import static java.nio.file.StandardCopyOption.ATOMIC_MOVE;
import static java.nio.file.StandardCopyOption.REPLACE_EXISTING;

public final class GenerateVersions {
    private static final Path OUTPUT = Path.of(".gradle/versions");
    private static final Path CACHE = OUTPUT.resolve("metadata");
    private static final String FROM = "1.7.10";
    private static final String THROUGH = "26.4.1";
    private static final String MOJANG = "https://piston-meta.mojang.com/";
    private static final String FABRIC = "https://meta.fabricmc.net/v2/versions/";
    private static final String NEO = "https://maven.neoforged.net/releases/net/neoforged/";
    private static final Pattern RELEASE = Pattern.compile("\\d+\\.\\d+(?:\\.\\d+)?");
    private static final Pattern NUMBER = Pattern.compile("\\d+");
    private static final Pattern JAVA = Pattern.compile("\"javaVersion\"\\s*:\\s*\\{([^{}]*)}");
    private static final Pattern FORGE_BUILD = Pattern.compile(
            "\\d+(?:\\.\\d+){2,3}(?:-\\d+(?:\\.[\\dx]+){1,2})?(?:-(?:beta|alpha)(?:\\.\\d+)?)?");
    private static final Pattern NEO_BUILD = Pattern.compile("\\d+(?:-(?:beta|alpha)(?:\\.\\d+)?)?");
    // Only flat objects and plain ASCII fields are used here
    private static final Pattern OBJECT = Pattern.compile("\\{([^{}]*)}");
    private static final Pattern FIELD = Pattern.compile("\"(\\w+)\"\\s*:\\s*(?:\"([^\"\\\\]*)\"|(true|false|\\d+))");
    private final HttpClient client;
    private final boolean offline;

    private GenerateVersions(HttpClient client, boolean offline) {
        this.client = client;
        this.offline = offline;
    }

    public static void main(String[] args) throws Exception {
        boolean offline = List.of(args).contains("--offline");
        Files.createDirectories(CACHE);
        var builder = HttpClient.newBuilder().followRedirects(HttpClient.Redirect.NORMAL)
                .connectTimeout(Duration.ofSeconds(15));
        if (!offline) {
            configureProxy(builder);
        }
        try (var client = builder.build()) {
            new GenerateVersions(client, offline).update();
        }
    }

    private void update() throws Exception {
        var games = new TreeMap<String, Map<String, String>>(GenerateVersions::compareVersions);
        for (var game : objects(fetch("minecraft.json", MOJANG + "mc/game/version_manifest_v2.json", null))) {
            if (!"release".equals(game.get("type"))) continue;
            String id = game.get("id");
            if (RELEASE.matcher(id).matches() && compareVersions(id, FROM) >= 0 && compareVersions(id, THROUGH) <= 0) {
                games.put(id, game);
            }
        }
        if (games.size() != 78 || !games.containsKey(FROM) || !games.containsKey(THROUGH)) {
            throw new IOException("Incomplete release history for " + FROM + " through " + THROUGH);
        }

        var fabric = new HashSet<String>();
        for (var mapping : objects(fetch("intermediary.json", FABRIC + "intermediary", null))) {
            String id = mapping.get("version");
            if (("net.fabricmc:intermediary:" + id).equals(mapping.get("maven"))) {
                fabric.add(id);
            }
        }
        String loader = objects(fetch("loaders.json", FABRIC + "loader", null)).stream()
                .filter(m -> "true".equals(m.get("stable")))
                .filter(m -> ("net.fabricmc:fabric-loader:" + m.get("version")).equals(m.get("maven")))
                .map(m -> m.get("version")).filter(v -> RELEASE.matcher(v).matches())
                .max(GenerateVersions::compareVersions).orElseThrow();
        var forge = versions("forge.xml", "https://maven.minecraftforge.net/net/minecraftforge/forge/");
        var legacyNeo = versions("legacyneo.xml", NEO + "forge/");
        var neo = versions("neoforge.xml", NEO + "neoforge/");
        // This build sorts an immutable mod list when opening Mods (NeoForge #2705)
        neo.remove("21.9.16-beta");

        var lines = new ArrayList<String>();
        lines.add("minecraft,loader,loaderVersion,java");
        var missing = new ArrayList<String>();
        var counts = new TreeMap<String, Integer>();
        try (var pool = Executors.newFixedThreadPool(5)) {
            var java = new HashMap<String, Future<Integer>>();
            games.forEach((id, game) -> java.put(id, pool.submit(() -> javaVersion(game))));
            for (String id : games.keySet()) {
                int release = java.get(id).get();
                var choices = new TreeMap<String, String>();
                if (fabric.contains(id)) {
                    choices.put("fabric", loader);
                }
                choices.put("forge", choose(forge, id + "-", true));
                if (id.equals("1.20.1")) {
                    choices.put("neoforge", choose(legacyNeo, id + "-", true));
                } else if (compareVersions(id, "1.20.2") >= 0) {
                    // 1.21 -> 21.0.*, 26.1 -> 26.1.0.*, 26.1.1 -> 26.1.1.*
                    String base = id.startsWith("1.") ? id.substring(2) : id;
                    if (id.indexOf('.') == id.lastIndexOf('.')) {
                        base += ".0";
                    }
                    choices.put("neoforge", choose(neo, base + ".", false));
                }
                choices.values().removeIf(v -> v == null);
                if (choices.isEmpty()) {
                    missing.add(id);
                }
                choices.forEach((kind, version) -> {
                    lines.add(id + "," + kind + "," + version + "," + release);
                    counts.merge(kind, 1, Integer::sum);
                });
            }
        }
        if (counts.getOrDefault("fabric", 0) < 50 || counts.getOrDefault("forge", 0) < 58
                || counts.getOrDefault("neoforge", 0) < 25) {
            throw new IOException("Incomplete loader metadata for " + FROM + " through " + THROUGH + " " + counts);
        }
        var assets = new ArrayList<String>();
        assets.add("minecraft,clientSha1,mappingsSha1,legacyPackFormat");
        for (String id : games.keySet()) {
            if (missing.contains(id)) continue;
            String json = Files.readString(CACHE.resolve(id + ".json"));
            String legacy = compareVersions(id, "1.14") < 0 ? legacyPackFormat(json) : "";
            assets.add(id + "," + asset(json, "client") + "," + asset(json, "client_mappings") + "," + legacy);
        }
        writeCsv(OUTPUT.resolve("targets.csv"), lines);
        writeCsv(OUTPUT.resolve("clients.csv"), assets);
        System.out.printf("%d targets %s across %d/%d releases%n", lines.size() - 1, counts,
                games.size() - missing.size(), games.size());
        System.out.println("No matching loader: " + String.join(", ", missing));
    }

    private static void writeCsv(Path file, List<String> lines) throws IOException {
        Path temp = Files.createTempFile(CACHE, file.getFileName().toString(), ".tmp");
        try {
            Files.writeString(temp, String.join("\n", lines) + "\n", UTF_8);
            Files.move(temp, file, ATOMIC_MOVE, REPLACE_EXISTING);
        } finally {
            Files.deleteIfExists(temp);
        }
    }

    // HttpClient ignores shell proxy settings
    private static void configureProxy(HttpClient.Builder builder) {
        String value = System.getenv("HTTPS_PROXY");
        if (value == null || value.isBlank() || System.getProperty("https.proxyHost") != null) return;
        URI endpoint = URI.create(value);
        if (!"http".equalsIgnoreCase(endpoint.getScheme())) return;
        var address = InetSocketAddress.createUnresolved(endpoint.getHost(), endpoint.getPort() < 0 ? 80 : endpoint.getPort());
        var proxy = new Proxy(Proxy.Type.HTTP, address);
        String[] bypass = System.getenv().getOrDefault("NO_PROXY", "").split(",");
        builder.proxy(new ProxySelector() {
            @Override
            public List<Proxy> select(URI uri) {
                for (String item : bypass) {
                    String domain = item.trim().replaceFirst("^\\*?\\.", "").replaceFirst(":443$", "");
                    if (domain.equals("*") || uri.getHost().equalsIgnoreCase(domain)
                            || uri.getHost().endsWith("." + domain)) {
                        return List.of(Proxy.NO_PROXY);
                    }
                }
                return List.of(proxy);
            }

            @Override
            public void connectFailed(URI uri, SocketAddress address, IOException failure) {
            }
        });
    }

    private static Map<String, String> object(String json, String key) {
        var object = Pattern.compile("\"" + Pattern.quote(key) + "\"\\s*:\\s*\\{([^{}]*)}").matcher(json);
        return object.find() ? fields(object.group(1)) : Map.of();
    }

    private static String asset(String json, String key) throws IOException {
        var values = object(json, key);
        String sha = values.getOrDefault("sha1", "");
        if (sha.matches("[0-9a-f]{40}") && values.getOrDefault("url", "").contains("/" + sha + "/")) {
            return sha;
        }
        if (values.isEmpty() && key.equals("client_mappings")) return "";
        throw new IOException("Missing official client hash");
    }

    private static List<Map<String, String>> objects(byte[] json) {
        return OBJECT.matcher(new String(json, UTF_8)).results().map(m -> fields(m.group(1))).toList();
    }

    private static Map<String, String> fields(String object) {
        var values = new HashMap<String, String>();
        var m = FIELD.matcher(object);
        while (m.find()) {
            values.put(m.group(1), m.group(2) == null ? m.group(3) : m.group(2));
        }
        return values;
    }

    private static String choose(List<String> versions, String prefix, boolean forgeLayout) {
        var format = forgeLayout ? FORGE_BUILD : NEO_BUILD;
        return versions.stream().filter(v -> v.startsWith(prefix)).map(v -> v.substring(prefix.length()))
                .filter(v -> format.matcher(v).matches())
                .max(Comparator.<String>comparingInt(v -> v.contains("-alpha") ? 0 : v.contains("-beta") ? 1 : 2)
                        .thenComparing(GenerateVersions::compareVersions).thenComparing(Comparator.naturalOrder()))
                .map(v -> forgeLayout ? v : prefix + v).orElse(null);
    }

    private static int compareVersions(String a, String b) {
        return Arrays.compare(numbers(a), numbers(b));
    }

    private static int[] numbers(String version) {
        return NUMBER.matcher(version).results().mapToInt(m -> Integer.parseInt(m.group())).toArray();
    }

    // Before 1.14 the client has no version.json. Its asset index points to the default resource pack.
    private String legacyPackFormat(String json) throws Exception {
        var index = object(json, "assetIndex");
        String sha = index.getOrDefault("sha1", "");
        String url = index.getOrDefault("url", "");
        String path = "v1/packages/" + sha + "/" + index.get("id") + ".json";
        if (!sha.matches("[0-9a-f]{40}") || !RELEASE.matcher(index.getOrDefault("id", "")).matches()
                || !(url.equals(MOJANG + path) || url.equals("https://launchermeta.mojang.com/" + path))) {
            throw new IOException("Unexpected asset index URL: " + url);
        }
        String assets = new String(fetch(sha + ".json", url, sha), UTF_8);
        String hash = object(assets, "pack.mcmeta").getOrDefault("hash", "");
        if (!hash.matches("[0-9a-f]{40}")) throw new IOException("Missing pack.mcmeta in " + url);
        String packUrl = "https://resources.download.minecraft.net/" + hash.substring(0, 2) + "/" + hash;
        String metadata = new String(fetch(hash + ".mcmeta", packUrl, hash), UTF_8);
        String format = object(metadata, "pack").getOrDefault("pack_format", "");
        if (!format.matches("[1-9][0-9]*")) throw new IOException("Invalid pack_format in " + packUrl);
        return format;
    }

    private static String digest(byte[] data) throws Exception {
        return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-1").digest(data));
    }

    private int javaVersion(Map<String, String> game) throws Exception {
        String id = game.get("id");
        String sha1 = game.get("sha1");
        String url = MOJANG + "v1/packages/" + sha1 + "/" + id + ".json";
        if (!url.equals(game.get("url")) || !sha1.matches("[0-9a-f]{40}")) {
            throw new IOException("Unexpected game metadata URL for " + id);
        }
        String json = new String(fetch(id + ".json", url, sha1), UTF_8);
        var java = JAVA.matcher(json);
        if (java.find()) return Integer.parseInt(fields(java.group(1)).get("majorVersion"));
        if (compareVersions(id, "1.17") < 0) return 8;
        throw new IOException("Missing javaVersion for " + id);
    }

    private List<String> versions(String file, String base) throws Exception {
        var factory = DocumentBuilderFactory.newDefaultInstance();
        factory.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true);
        var xml = new ByteArrayInputStream(fetch(file, base + "maven-metadata.xml", null));
        var tags = factory.newDocumentBuilder().parse(xml).getElementsByTagName("version");
        var versions = new ArrayList<String>();
        for (int i = 0; i < tags.getLength(); i++) {
            versions.add(tags.item(i).getTextContent().trim());
        }
        return versions;
    }

    private byte[] fetch(String file, String url, String sha1) throws Exception {
        Path path = CACHE.resolve(file);
        if (offline && Files.notExists(path)) {
            throw new IOException("Missing " + file + ". Run Gradle once without --offline to cache the version metadata");
        }
        if (offline || sha1 != null && Files.exists(path)) {
            byte[] bytes = Files.readAllBytes(path);
            if (sha1 == null || sha1.equals(digest(bytes))) return bytes;
            if (offline) throw new IOException("Invalid cached SHA-1 for " + file);
        }
        var request = HttpRequest.newBuilder(URI.create(url)).timeout(Duration.ofSeconds(30)).build();
        var response = client.send(request, HttpResponse.BodyHandlers.ofByteArray());
        if (response.statusCode() != 200) {
            throw new IOException("HTTP " + response.statusCode() + " " + url);
        }
        byte[] bytes = response.body();
        if (sha1 != null && !sha1.equals(digest(bytes))) {
            throw new IOException("Invalid SHA-1 for " + url);
        }
        Files.write(path, bytes);
        return bytes;
    }
}

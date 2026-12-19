package cn.gtemc.p2ponline.net;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.InterruptedIOException;
import java.net.HttpURLConnection;
import java.net.InetAddress;
import java.net.URL;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.Locale;
import java.util.regex.Pattern;

final class NodeUpdates {
    private static final Pattern INVALID_TEXT = Pattern.compile(
            "[\\x00-\\x08\\x0b\\x0c\\x0e-\\x1f\\x7f-\\x9f\\ufffd]"
                    + "|(?i)<!doctype\\b|</?(?:html|head|body|title|script|pre|iframe|div|table)\\b");

    private NodeUpdates() {
    }

    static String utf8(byte[] bytes) throws IOException {
        String text = StandardCharsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(bytes)).toString();
        return text.startsWith("\ufeff") ? text.substring(1) : text;
    }

    static String decode(byte[] bytes) throws IOException {
        String text = utf8(bytes);
        if (INVALID_TEXT.matcher(text).find()) {
            throw new IOException("Invalid directory text");
        }
        return text;
    }

    static String read(Path directory, String name, int limit) {
        try {
            return decode(readBytes(directory, name, limit));
        } catch (IOException | SecurityException ignored) {
            return "";
        }
    }

    static byte[] readBytes(Path directory, String name, int limit) throws IOException {
        Path file = directory.resolve(name);
        checkDirectory(directory);
        checkFile(file);
        try (InputStream input = Files.newInputStream(file, LinkOption.NOFOLLOW_LINKS)) {
            return bounded(input, limit);
        }
    }

    static HttpURLConnection open(URL url) throws IOException {
        if (!"https".equals(url.getProtocol())) {
            throw new IOException("Expected an HTTPS directory");
        }
        for (InetAddress ip : InetAddress.getAllByName(url.getHost())) {
            if (!Invite.usable(ip)) {
                throw new IOException("Non-public directory address");
            }
        }
        return (HttpURLConnection) url.openConnection();
    }

    static byte[] download(URL url, int limit) throws IOException {
        return download(url, limit, NodeUpdates::open);
    }

    static byte[] download(URL url, int limit, Connection connection) throws IOException {
        HttpURLConnection http = connection.open(url);
        try {
            http.setInstanceFollowRedirects(false);
            http.setUseCaches(false);
            http.setConnectTimeout(5_000);
            http.setReadTimeout(8_000);
            http.setRequestProperty("Accept-Encoding", "identity");
            int status = http.getResponseCode();
            if (status != HttpURLConnection.HTTP_OK) {
                throw new IOException("Node list HTTP status " + status);
            }
            String type = http.getContentType();
            if (type != null && type.toLowerCase(Locale.ROOT).contains("html")) {
                throw new IOException("Expected a text directory");
            }
            long length = http.getContentLengthLong();
            if (length > limit) throw new IOException("Node list too large");
            try (InputStream input = http.getInputStream()) {
                byte[] bytes = bounded(input, limit);
                if (length >= 0 && length != bytes.length) {
                    throw new IOException("Incomplete node list");
                }
                return bytes;
            }
        } finally {
            http.disconnect();
        }
    }

    static byte[] bounded(InputStream input, int limit) throws IOException {
        ByteArrayOutputStream output = new ByteArrayOutputStream();
        byte[] buffer = new byte[4096];
        int n;
        while ((n = input.read(buffer, 0, Math.min(buffer.length, limit + 1 - output.size()))) >= 0) {
            checkInterrupted();
            if (output.size() + n > limit) {
                throw new IOException("Node list too large");
            }
            output.write(buffer, 0, n);
        }
        return output.toByteArray();
    }

    static void checkInterrupted() throws InterruptedIOException {
        if (Thread.currentThread().isInterrupted()) {
            throw new InterruptedIOException("Node update interrupted");
        }
    }

    static void checkDirectory(Path directory) throws IOException {
        for (Path p = directory; p != null; p = p.getParent()) {
            if (Files.isSymbolicLink(p)) {
                throw new IOException("Linked node directory");
            }
        }
    }

    private static void checkFile(Path file) throws IOException {
        if (!Files.notExists(file, LinkOption.NOFOLLOW_LINKS) && !Files.isRegularFile(file, LinkOption.NOFOLLOW_LINKS)) {
            throw new IOException("Invalid node file " + file.getFileName());
        }
    }

    static void delete(Path directory, String... files) throws IOException {
        checkDirectory(directory);
        if (Files.notExists(directory, LinkOption.NOFOLLOW_LINKS)) return;
        if (!Files.isDirectory(directory, LinkOption.NOFOLLOW_LINKS)) {
            throw new IOException("Invalid cache directory");
        }
        // Preflight checks prevent partial deletion when a path is invalid
        for (String file : files) {
            checkFile(directory.resolve(file));
        }
        for (String file : files) {
            Files.deleteIfExists(directory.resolve(file));
        }
    }

    static void save(Path directory, String file, byte[] bytes) throws IOException {
        checkInterrupted();
        checkDirectory(directory);
        Files.createDirectories(directory);
        if (!Files.isDirectory(directory, LinkOption.NOFOLLOW_LINKS)) {
            throw new IOException("Invalid cache directory");
        }
        Path target = directory.resolve(file);
        checkFile(target);
        Path temporary = Files.createTempFile(directory, file, ".tmp");
        try {
            Files.write(temporary, bytes, StandardOpenOption.WRITE, StandardOpenOption.SYNC, LinkOption.NOFOLLOW_LINKS);
            checkInterrupted();
            Files.move(temporary, target,
                    StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
        } finally {
            Files.deleteIfExists(temporary);
        }
    }

    interface Connection {
        HttpURLConnection open(URL url) throws IOException;
    }
}

package com.mycompany.filetransferwithui.connections;

import com.mycompany.filetransferwithui.helpers.NetworkHelper;
import com.mycompany.filetransferwithui.interfaces.ITcpIpObserver;
import com.mycompany.filetransferwithui.models.AppSettings;
import com.mycompany.filetransferwithui.models.FileItemModel;
import com.google.gson.Gson;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.BindException;
import java.net.InetSocketAddress;
import java.net.URLDecoder;
import java.net.URLEncoder;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.charset.StandardCharsets;
import java.nio.file.FileAlreadyExistsException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.nio.file.StandardOpenOption;
import java.security.SecureRandom;
import java.util.ArrayList;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.Executors;
import java.util.logging.Level;
import java.util.logging.Logger;

/**
 * Serves a one page uploader on the local network so a phone can send files
 * from its browser, with no app to install.
 *
 * <p>Everything lives under a random token path, the server is bound to one
 * LAN address, and it only runs while the user has the panel switched on.
 * Uploads are streamed to disk, so a large file never sits in memory.</p>
 */
public class WebTransferServer {

    private static final Logger LOG = Logger.getLogger(WebTransferServer.class.getName());

    /** Tried in order; the first free one wins, otherwise the OS picks. */
    private static final int[] CANDIDATE_PORTS = {8080, 8081, 8082, 8090, 9080};

    private static final int STREAM_BUFFER_SIZE = 256 * 1024;

    private final AppSettings settings;
    private final List<ITcpIpObserver> observers = new ArrayList<>();
    private final SecureRandom random = new SecureRandom();

    /**
     * The files the user chose to offer to the phone, and the only ones this
     * server will hand out. The save folder is never listed: whoever has the
     * link could otherwise read everything that has ever been sent here.
     */
    private final Map<String, Path> shared = new LinkedHashMap<>();
    private final AtomicLong sharedIds = new AtomicLong();

    private HttpServer http;
    private String token;
    private String address;
    private int port;
    private Path saveDir;

    public WebTransferServer(AppSettings settings) {
        this.settings = settings;
    }

    public void hookObservers(ITcpIpObserver observer) {
        observers.add(observer);
    }

    public void unHookObservers(ITcpIpObserver observer) {
        observers.remove(observer);
    }

    public synchronized boolean isRunning() {
        return http != null;
    }

    /** The address to put in the QR code, e.g. {@code http://192.168.1.42:8080/a7f3.../}. */
    public synchronized String getUrl() {
        if (http == null) {
            return null;
        }
        return "http://" + address + ":" + port + "/" + token + "/";
    }

    public synchronized void start() throws IOException {
        if (http != null) {
            return;
        }

        address = pickLanAddress();
        if (address == null) {
            throw new IOException("No local network address found. Connect to a Wi-Fi or Ethernet network first.");
        }

        // Settled once, before anything is accepted. Finding out per request
        // meant a folder the app cannot write turned every single upload into
        // an opaque 500, with the reason only in the log.
        saveDir = resolveSaveDir();

        byte[] secret = new byte[16];
        random.nextBytes(secret);
        token = Base64.getUrlEncoder().withoutPadding().encodeToString(secret);

        http = bind(address);
        http.createContext("/", this::route);
        http.setExecutor(Executors.newFixedThreadPool(4, runnable -> {
            Thread worker = new Thread(runnable, "WebTransferServer");
            worker.setDaemon(true);
            return worker;
        }));
        http.start();
        LOG.log(Level.INFO, "Phone transfer server listening on {0}", getUrl());
    }

    public synchronized void stop() {
        if (http == null) {
            return;
        }
        http.stop(0);
        http = null;
        token = null;
        address = null;
        saveDir = null;
        clearShared();
        port = 0;
    }

    /**
     * The folder uploads land in. The configured one wins when it can be
     * written; otherwise the phone would be useless, so this falls back to the
     * user's Downloads folder and the panel says which one is in use. A
     * settings file carried over from another machine is the usual reason: a
     * macOS path lands under C:\Users on Windows, where creating a folder
     * needs an administrator.
     */
    private Path resolveSaveDir() throws IOException {
        List<Path> candidates = new ArrayList<>();
        String configured = settings.getSaveFolderPath();
        if (configured != null && !configured.isBlank()) {
            candidates.add(Paths.get(configured.trim()));
        }
        String home = System.getProperty("user.home");
        if (home != null && !home.isBlank()) {
            candidates.add(Paths.get(home, "Downloads"));
            candidates.add(Paths.get(home));
        }

        IOException lastFailure = null;
        for (Path candidate : candidates) {
            try {
                Files.createDirectories(candidate);
                // Creating the folder does not prove anything can be put in it.
                Path probe = Files.createTempFile(candidate, ".jft-write-test", null);
                Files.deleteIfExists(probe);
                if (!candidate.equals(candidates.get(0))) {
                    LOG.log(Level.WARNING, "Save folder {0} is not usable; falling back to {1}",
                            new Object[]{configured, candidate});
                }
                return candidate;
            } catch (IOException | RuntimeException ex) {
                lastFailure = ex instanceof IOException ? (IOException) ex : new IOException(ex);
            }
        }
        throw new IOException("Cannot write to the save folder ("
                + configured + "). Pick another one in Settings.", lastFailure);
    }

    private HttpServer bind(String lanAddress) throws IOException {
        for (int candidate : CANDIDATE_PORTS) {
            try {
                HttpServer server = HttpServer.create(new InetSocketAddress(lanAddress, candidate), 0);
                port = candidate;
                return server;
            } catch (BindException ignored) {
                // Port is taken, try the next one.
            }
        }
        HttpServer server = HttpServer.create(new InetSocketAddress(lanAddress, 0), 0);
        port = server.getAddress().getPort();
        return server;
    }

    private static String pickLanAddress() {
        String fallback = null;
        for (String candidate : NetworkHelper.getLocalHostAddresses()) {
            if (candidate == null || candidate.startsWith("127.")) {
                continue;
            }
            // Prefer the usual home and office ranges over virtual adapters.
            if (candidate.startsWith("192.168.") || candidate.startsWith("10.")) {
                return candidate;
            }
            fallback = candidate;
        }
        return fallback;
    }

    private void route(HttpExchange exchange) throws IOException {
        try {
            String path = exchange.getRequestURI().getPath();
            String expected = "/" + token;

            // Anything that does not carry the token is not told why it failed.
            if (token == null || !path.equals(expected) && !path.startsWith(expected + "/")) {
                send(exchange, 404, "text/plain; charset=utf-8", "Not found".getBytes(StandardCharsets.UTF_8));
                return;
            }

            String rest = path.substring(expected.length());
            if (rest.isEmpty()) {
                // Send the browser to the canonical path, so whatever it shows
                // in the address bar already ends in a slash.
                exchange.getResponseHeaders().add("Location", expected + "/");
                exchange.sendResponseHeaders(301, -1);
            } else if (rest.equals("/")) {
                servePage(exchange);
            } else if (rest.equals("/upload")) {
                receiveUpload(exchange);
            } else if (rest.equals("/files")) {
                serveSharedList(exchange);
            } else if (rest.startsWith("/get/")) {
                serveSharedFile(exchange, rest.substring("/get/".length()));
            } else {
                send(exchange, 404, "text/plain; charset=utf-8", "Not found".getBytes(StandardCharsets.UTF_8));
            }
        } catch (IOException | RuntimeException ex) {
            LOG.log(Level.WARNING, "Phone transfer request failed", ex);
            try {
                send(exchange, 500, "text/plain; charset=utf-8", "Upload failed".getBytes(StandardCharsets.UTF_8));
            } catch (IOException ignored) {
                // The peer is already gone.
            }
        } finally {
            exchange.close();
        }
    }

    private void servePage(HttpExchange exchange) throws IOException {
        if (!exchange.getRequestMethod().equalsIgnoreCase("GET")) {
            send(exchange, 405, "text/plain; charset=utf-8", "Method not allowed".getBytes(StandardCharsets.UTF_8));
            return;
        }
        byte[] page;
        try (InputStream in = getClass().getResourceAsStream("/web/upload.html")) {
            if (in == null) {
                throw new IOException("/web/upload.html is missing from the jar");
            }
            page = in.readAllBytes();
        }
        exchange.getResponseHeaders().add("Cache-Control", "no-store");
        send(exchange, 200, "text/html; charset=utf-8", page);
    }

    /**
     * Takes one file as the raw request body, with its name in a header. The
     * browser sends each file on its own request, which keeps multipart
     * parsing out of this server and gives the phone a progress bar per file.
     */
    private void receiveUpload(HttpExchange exchange) throws IOException {
        if (!exchange.getRequestMethod().equalsIgnoreCase("PUT")
                && !exchange.getRequestMethod().equalsIgnoreCase("POST")) {
            send(exchange, 405, "text/plain; charset=utf-8", "Method not allowed".getBytes(StandardCharsets.UTF_8));
            return;
        }

        String rawName = exchange.getRequestHeaders().getFirst("X-Filename");
        String fileName = safeFileName(rawName == null ? null
                : URLDecoder.decode(rawName, StandardCharsets.UTF_8));

        long declared = -1;
        String declaredHeader = exchange.getRequestHeaders().getFirst("X-Filesize");
        if (declaredHeader != null) {
            try {
                declared = Long.parseLong(declaredHeader.trim());
            } catch (NumberFormatException ignored) {
                // Only used for the progress readout.
            }
        }

        Path baseDir = saveDir;
        Path partial = reserveUpload(baseDir, fileName);
        String reserved = withoutPartSuffix(partial.getFileName().toString());
        Path target = baseDir.resolve(reserved);

        FileItemModel model = new FileItemModel(reserved, 0, "00:00", "");
        model.setTotalBytes(Math.max(declared, 0));
        model.setStatus(FileItemModel.Status.ACTIVE);
        model.setFile(target.toFile());
        notifyNewFile(model);

        long received = 0;
        try (InputStream body = exchange.getRequestBody();
                OutputStream out = Files.newOutputStream(partial,
                        StandardOpenOption.WRITE, StandardOpenOption.TRUNCATE_EXISTING)) {

            byte[] buffer = new byte[STREAM_BUFFER_SIZE];
            int read;
            int lastPercent = -1;
            while ((read = body.read(buffer)) >= 0) {
                out.write(buffer, 0, read);
                received += read;
                model.setTransferredBytes(received);

                if (declared > 0) {
                    int percent = (int) (received * 100 / declared);
                    if (percent != lastPercent) {
                        notifyPercentage(model, percent);
                        lastPercent = percent;
                    }
                }
            }
        } catch (IOException ex) {
            Files.deleteIfExists(partial);
            model.setStatus(FileItemModel.Status.FAILED);
            model.setTransferSpeed("Failed");
            notifyPercentage(model, 0);
            throw ex;
        }

        target = publish(partial);
        model.setFileName(target.getFileName().toString());
        model.setFile(target.toFile());

        model.setTotalBytes(received);
        model.setTransferredBytes(received);
        model.setStatus(FileItemModel.Status.DONE);
        model.setTransferSpeed("Completed!");
        model.setSpeedBytesPerSecond(0);
        notifyPercentage(model, 100);

        send(exchange, 200, "text/plain; charset=utf-8",
                ("Saved " + target.getFileName()).getBytes(StandardCharsets.UTF_8));
    }

    /**
     * Reduces whatever the phone sent to a bare file name. A browser may send a
     * relative path, and a hostile client may send anything at all, so the name
     * is stripped to its last segment and cleaned of what a path could use.
     */
    /**
     * Offers files to the phone. Returns how many are on offer afterwards.
     * Only what goes through here can be downloaded.
     */
    public synchronized int shareFiles(List<File> files) {
        if (files != null) {
            for (File file : files) {
                if (file == null || !file.isFile()) {
                    continue;
                }
                Path path = file.toPath().toAbsolutePath().normalize();
                if (!shared.containsValue(path)) {
                    shared.put(Long.toString(sharedIds.incrementAndGet()), path);
                }
            }
        }
        return shared.size();
    }

    public synchronized void clearShared() {
        shared.clear();
    }

    public synchronized int sharedCount() {
        return shared.size();
    }

    private synchronized List<Map<String, Object>> sharedSnapshot() {
        List<Map<String, Object>> list = new ArrayList<>();
        for (Map.Entry<String, Path> entry : shared.entrySet()) {
            Path path = entry.getValue();
            long size;
            try {
                if (!Files.isReadable(path) || Files.isDirectory(path)) {
                    continue;
                }
                size = Files.size(path);
            } catch (IOException ex) {
                // Moved or deleted since it was shared; simply not offered.
                continue;
            }
            Map<String, Object> item = new LinkedHashMap<>();
            item.put("id", entry.getKey());
            item.put("name", path.getFileName().toString());
            item.put("size", size);
            list.add(item);
        }
        return list;
    }

    private synchronized Path sharedPath(String id) {
        return shared.get(id);
    }

    /** What the computer is currently offering, for the phone to list. */
    private void serveSharedList(HttpExchange exchange) throws IOException {
        if (!exchange.getRequestMethod().equalsIgnoreCase("GET")) {
            send(exchange, 405, "text/plain; charset=utf-8", "Method not allowed".getBytes(StandardCharsets.UTF_8));
            return;
        }
        byte[] body = new Gson().toJson(sharedSnapshot()).getBytes(StandardCharsets.UTF_8);
        exchange.getResponseHeaders().add("Cache-Control", "no-store");
        send(exchange, 200, "application/json; charset=utf-8", body);
    }

    /**
     * Hands one shared file to the phone. Range is answered because a browser
     * asks for one to seek inside a video, and to pick a download up where it
     * stopped; without it a dropped download starts over.
     */
    private void serveSharedFile(HttpExchange exchange, String rawId) throws IOException {
        if (!exchange.getRequestMethod().equalsIgnoreCase("GET")) {
            send(exchange, 405, "text/plain; charset=utf-8", "Method not allowed".getBytes(StandardCharsets.UTF_8));
            return;
        }

        String id = URLDecoder.decode(rawId, StandardCharsets.UTF_8);
        Path file = sharedPath(id);
        if (file == null || !Files.isReadable(file) || Files.isDirectory(file)) {
            send(exchange, 404, "text/plain; charset=utf-8", "Not found".getBytes(StandardCharsets.UTF_8));
            return;
        }

        long size = Files.size(file);
        long start = 0;
        long end = size - 1;
        boolean partial = false;

        String range = exchange.getRequestHeaders().getFirst("Range");
        long[] asked = parseRange(range, size);
        if (asked == null && range != null) {
            exchange.getResponseHeaders().add("Content-Range", "bytes */" + size);
            send(exchange, 416, "text/plain; charset=utf-8", "Bad range".getBytes(StandardCharsets.UTF_8));
            return;
        }
        if (asked != null) {
            start = asked[0];
            end = asked[1];
            partial = true;
        }

        long count = size == 0 ? 0 : end - start + 1;
        String name = file.getFileName().toString();

        exchange.getResponseHeaders().add("Accept-Ranges", "bytes");
        exchange.getResponseHeaders().add("Cache-Control", "no-store");
        // RFC 5987, so a Turkish name survives the trip.
        exchange.getResponseHeaders().add("Content-Disposition",
                "attachment; filename=\"" + asciiName(name) + "\"; filename*=UTF-8''"
                + URLEncoder.encode(name, StandardCharsets.UTF_8).replace("+", "%20"));
        exchange.getResponseHeaders().add("Content-Type", "application/octet-stream");
        if (partial) {
            exchange.getResponseHeaders().add("Content-Range",
                    "bytes " + start + "-" + end + "/" + size);
        }
        exchange.sendResponseHeaders(partial ? 206 : 200, count == 0 ? -1 : count);

        if (count == 0) {
            return;
        }

        try (FileChannel channel = FileChannel.open(file, StandardOpenOption.READ);
                OutputStream out = exchange.getResponseBody()) {
            channel.position(start);
            byte[] buffer = new byte[STREAM_BUFFER_SIZE];
            ByteBuffer window = ByteBuffer.wrap(buffer);
            long remaining = count;
            while (remaining > 0) {
                window.clear();
                window.limit((int) Math.min(buffer.length, remaining));
                int read = channel.read(window);
                if (read < 0) {
                    break;
                }
                out.write(buffer, 0, read);
                remaining -= read;
            }
        }
    }

    /**
     * bytes=start-end, bytes=start- or bytes=-suffix. Null means either there
     * was no header or it made no sense; the caller tells the two apart.
     */
    static long[] parseRange(String header, long size) {
        if (header == null || !header.startsWith("bytes=") || size <= 0) {
            return null;
        }
        String spec = header.substring("bytes=".length()).trim();
        // Only the first range is honoured; browsers ask for one at a time.
        int comma = spec.indexOf(',');
        if (comma >= 0) {
            spec = spec.substring(0, comma).trim();
        }
        int dash = spec.indexOf('-');
        if (dash < 0) {
            return null;
        }
        String from = spec.substring(0, dash).trim();
        String to = spec.substring(dash + 1).trim();
        try {
            long start;
            long end;
            if (from.isEmpty()) {
                long suffix = Long.parseLong(to);
                if (suffix <= 0) {
                    return null;
                }
                start = Math.max(0, size - suffix);
                end = size - 1;
            } else {
                start = Long.parseLong(from);
                end = to.isEmpty() ? size - 1 : Long.parseLong(to);
            }
            if (start < 0 || start >= size || end < start) {
                return null;
            }
            return new long[]{start, Math.min(end, size - 1)};
        } catch (NumberFormatException ex) {
            return null;
        }
    }

    /** A plain fallback name for clients that ignore filename*. */
    static String asciiName(String name) {
        StringBuilder out = new StringBuilder(name.length());
        for (int i = 0; i < name.length(); i++) {
            char c = name.charAt(i);
            out.append(c >= 32 && c < 127 && c != '"' && c != '\\' ? c : '_');
        }
        return out.length() == 0 ? "file" : out.toString();
    }

    static String safeFileName(String raw) {
        if (raw == null || raw.isBlank()) {
            return "upload.bin";
        }
        String name = raw.replace('\\', '/');
        int slash = name.lastIndexOf('/');
        if (slash >= 0) {
            name = name.substring(slash + 1);
        }
        name = name.replaceAll("[\\x00-\\x1F\\x7F]", "");
        name = name.replaceAll("[:*?\"<>|]", "_");
        name = name.trim();
        while (name.startsWith(".")) {
            name = name.substring(1);
        }
        if (name.isEmpty()) {
            return "upload.bin";
        }
        if (name.length() > 150) {
            name = name.substring(name.length() - 150);
        }
        // Windows refuses these whatever the extension is.
        String withoutExtension = name.contains(".") ? name.substring(0, name.indexOf('.')) : name;
        if (withoutExtension.toUpperCase(Locale.ENGLISH).matches("CON|PRN|AUX|NUL|COM[1-9]|LPT[1-9]")) {
            name = "_" + name;
        }
        return name;
    }

    /** Never overwrites: "photo.jpg" becomes "photo (1).jpg" when it is taken. */
    /**
     * Takes a name by creating its .part file, instead of asking whether a
     * name is free and trusting that answer later on. Two phones sending the
     * same camera name at the same moment both got "free", both wrote the
     * same partial, and one photo was lost while both were told it saved.
     */
    private static Path reserveUpload(Path baseDir, String fileName) throws IOException {
        Path resolved = baseDir.resolve(fileName).normalize();
        if (!resolved.startsWith(baseDir.normalize())) {
            resolved = baseDir.resolve("upload.bin");
        }
        String name = resolved.getFileName().toString();

        for (int i = 0; i < 1000; i++) {
            String candidate = i == 0 ? name : withSuffix(name, Integer.toString(i));
            if (Files.exists(baseDir.resolve(candidate))) {
                continue;
            }
            try {
                return Files.createFile(baseDir.resolve(candidate + ".part"));
            } catch (FileAlreadyExistsException heldByAnotherUpload) {
                // Someone is mid-upload under this name; try the next one.
            }
        }
        return Files.createFile(baseDir.resolve(
                withSuffix(name, Long.toString(System.nanoTime())) + ".part"));
    }

    /**
     * Puts the finished upload on its name. A plain move, not
     * REPLACE_EXISTING: holding the .part keeps other uploads off this name,
     * but a name can still be taken by one that finished in between, and
     * replacing would delete that file.
     */
    private static Path publish(Path partial) throws IOException {
        Path baseDir = partial.getParent();
        String name = withoutPartSuffix(partial.getFileName().toString());

        for (int i = 0; i < 1000; i++) {
            Path target = baseDir.resolve(i == 0 ? name : withSuffix(name, Integer.toString(i)));
            try {
                Files.move(partial, target);
                return target;
            } catch (FileAlreadyExistsException taken) {
                // Taken since the name was reserved.
            }
        }
        Path target = baseDir.resolve(withSuffix(name, Long.toString(System.nanoTime())));
        Files.move(partial, target);
        return target;
    }

    /** photo.jpg and 1 become photo (1).jpg. */
    private static String withSuffix(String name, String suffix) {
        int dot = name.lastIndexOf('.');
        String stem = dot > 0 ? name.substring(0, dot) : name;
        String extension = dot > 0 ? name.substring(dot) : "";
        return stem + " (" + suffix + ")" + extension;
    }

    private static String withoutPartSuffix(String partialName) {
        return partialName.substring(0, partialName.length() - ".part".length());
    }

    private static void send(HttpExchange exchange, int status, String contentType, byte[] body) throws IOException {
        exchange.getResponseHeaders().add("Content-Type", contentType);
        exchange.sendResponseHeaders(status, body.length);
        try (OutputStream out = exchange.getResponseBody()) {
            out.write(body);
        }
    }

    private void notifyNewFile(FileItemModel model) {
        for (ITcpIpObserver observer : new ArrayList<>(observers)) {
            observer.newGetFileRequested(model);
        }
    }

    private void notifyPercentage(FileItemModel model, double percentage) {
        for (ITcpIpObserver observer : new ArrayList<>(observers)) {
            observer.percentageChangedGetRequested(model, percentage);
        }
    }

    /** Where files actually land, which is not always what Settings says. */
    public synchronized String getSaveFolder() {
        return saveDir == null ? null : saveDir.toString();
    }
}

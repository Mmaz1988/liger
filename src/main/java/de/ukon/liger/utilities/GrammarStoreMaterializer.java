package de.ukon.liger.utilities;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

import java.io.IOException;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.DirectoryStream;
import java.nio.file.FileAlreadyExistsException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.nio.file.StandardCopyOption;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Base64;
import java.util.Comparator;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.logging.Logger;
import java.util.regex.Pattern;
import java.util.stream.Stream;

/**
 * Writes a grammar store (the Redis API's {@code grammar_store:<store>:*}, see xleplusglue's
 * docs/plans/GRAMMAR_STORE_PLAN.md) to disk so XLE can load a grammar from it.
 *
 * <p>XLE only reads files, so a grammar edited in the browser's grammar explorer has to land
 * somewhere on disk before it can be parsed with. The whole store is written, not just the
 * chosen grammar's files: relative {@code FILES} in a CONFIG, a grammar's {@code liger/}
 * configs and the lexica they list then resolve exactly as they do in the checkout's
 * {@code grammars/} folder, which the store mirrors.
 *
 * <p>Each store revision gets its own folder, {@code <cache>/<store>/r<revision>/}, written
 * into a temporary folder first and moved into place, so a folder that exists is complete;
 * a revision already on disk is reused. Only the newest {@link #KEEP} revisions are kept.
 */
public class GrammarStoreMaterializer {

    private static final Logger LOGGER = Logger.getLogger(GrammarStoreMaterializer.class.getName());
    private static final Pattern STORE_NAME = Pattern.compile("[A-Za-z0-9_-]+");
    private static final Pattern REVISION_DIR = Pattern.compile("r(\\d+)");
    static final int KEEP = 5;

    /** Where the Redis API listens; the compose stack sets {@code http://redis:8083}. */
    public static String defaultApi() {
        String env = System.getenv("GRAMMAR_STORE_URL");
        return env == null || env.isBlank() ? "http://localhost:8083" : env;
    }

    /** Relative to the process's working directory, like the {@code ./grammars} paths. */
    public static Path defaultCacheRoot() {
        return Paths.get(".", "grammar_store_cache");
    }

    public record Result(String grammar, String store, long revision, long currentRevision, boolean reused) {
    }

    public static class StoreException extends RuntimeException {
        public enum Kind { BAD_REQUEST, NOT_FOUND, GONE }

        public final Kind kind;

        StoreException(String message, Kind kind) {
            super(message);
            this.kind = kind;
        }
    }

    private final String api;
    private final Path cacheRoot;
    // HTTP/1.1: by default the client offers an h2c upgrade on plain http, and uvicorn (the
    // Redis API) then reads the POST as having no body (422 "Field required").
    private final HttpClient http = HttpClient.newBuilder().version(HttpClient.Version.HTTP_1_1)
            .connectTimeout(Duration.ofSeconds(10)).build();
    private final ObjectMapper mapper = new ObjectMapper();

    public GrammarStoreMaterializer(String api, Path cacheRoot) {
        this.api = api.endsWith("/") ? api.substring(0, api.length() - 1) : api;
        this.cacheRoot = cacheRoot;
    }

    /**
     * Writes a store revision to disk (unless it is there already) and returns the path of
     * {@code grammarPath} inside it. {@code revision} null means the current one; a given
     * revision must still be in the store's history (else a GONE StoreException). Either way
     * the revision is pinned in that history first, so a session that records it can be
     * restored. {@code activeGrammar} (the grammar XLE has loaded now; may be null) keeps
     * its revision folder from being pruned.
     */
    public synchronized Result materialize(String store, String grammarPath, Long revision,
                                           String activeGrammar) throws IOException {
        if (store == null || !STORE_NAME.matcher(store).matches()) {
            throw new StoreException("Not a store name: " + store, StoreException.Kind.BAD_REQUEST);
        }
        String relative = checkRelative(grammarPath);

        Map<String, Object> pin = new java.util.HashMap<>();
        if (revision != null) {
            pin.put("revision", revision);
        }
        JsonNode snapshot = post("/grammar_store/" + encode(store) + "/snapshot", pin);
        long pinned = snapshot.path("revision").asLong(0);
        long current = snapshot.path("currentRevision").asLong(pinned);
        JsonNode files = snapshot.path("files");
        List<String> paths = new ArrayList<>();
        files.fieldNames().forEachRemaining(paths::add);
        if (!paths.contains(relative)) {
            throw new StoreException("The store '" + store + "' has no file " + relative + " at r" + pinned
                    + (paths.isEmpty() ? " (the store is empty)" : ""), StoreException.Kind.NOT_FOUND);
        }

        Path storeDir = cacheRoot.resolve(store);
        Path target = storeDir.resolve("r" + pinned);
        boolean reused = Files.isDirectory(target);
        if (!reused) {
            write(store, pinned, files, paths, storeDir, target);
            prune(storeDir, activeGrammar);
        }
        Path grammar = target.resolve(relative);
        LOGGER.info((reused ? "Reusing" : "Wrote") + " grammar store '" + store + "' r" + pinned
                + " (current r" + current + ") at " + target);
        return new Result(spell(grammar), store, pinned, current, reused);
    }

    private void write(String store, long revision, JsonNode files, List<String> live, Path storeDir,
                       Path target) throws IOException {
        Files.createDirectories(storeDir);
        Path temp = storeDir.resolve(".writing-" + UUID.randomUUID());
        try {
            JsonNode contents = post("/grammar_store/" + encode(store) + "/read",
                    Map.of("paths", live, "revision", revision)).path("files");
            // Both sides normalized: the default cache root is "./grammar_store_cache", and
            // normalize() drops that "." from the file but not from an unnormalized temp.
            Path base = temp.toAbsolutePath().normalize();
            for (String path : live) {
                Path file = base.resolve(checkRelative(path)).normalize();
                if (!file.startsWith(base)) {
                    throw new StoreException("Refusing a store path outside the store: " + path,
                            StoreException.Kind.BAD_REQUEST);
                }
                JsonNode stored = contents.path(path);
                byte[] data;
                if (stored.has("text")) {
                    data = stored.get("text").asText().getBytes(StandardCharsets.UTF_8);
                } else if (stored.has("base64")) {
                    data = Base64.getDecoder().decode(stored.get("base64").asText());
                } else {
                    // Deleted between the manifest and the read: the next request sees a newer revision.
                    throw new StoreException("The store changed while it was being read (" + path
                            + "); try again", StoreException.Kind.BAD_REQUEST);
                }
                String expected = files.path(path).path("sha256").asText();
                if (!expected.equals(sha256(data))) {
                    throw new StoreException("The store changed while it was being read (" + path
                            + "); try again", StoreException.Kind.BAD_REQUEST);
                }
                Files.createDirectories(file.getParent());
                Files.write(file, data);
            }
            try {
                Files.move(temp, target, StandardCopyOption.ATOMIC_MOVE);
            } catch (AtomicMoveNotSupportedException e) {
                Files.move(temp, target);
            } catch (FileAlreadyExistsException e) {
                // Written by another request meanwhile: same revision, same content.
            }
        } finally {
            deleteTree(temp);
        }
    }

    /** Keeps the newest {@link #KEEP} revision folders, and the one the active grammar is in. */
    private void prune(Path storeDir, String activeGrammar) throws IOException {
        Path active = activeGrammar == null || activeGrammar.isBlank() ? null
                : Paths.get(activeGrammar).toAbsolutePath().normalize();
        List<Path> revisions = new ArrayList<>();
        try (DirectoryStream<Path> dirs = Files.newDirectoryStream(storeDir)) {
            for (Path dir : dirs) {
                if (REVISION_DIR.matcher(dir.getFileName().toString()).matches()) {
                    revisions.add(dir);
                }
            }
        }
        revisions.sort(Comparator.comparingLong(GrammarStoreMaterializer::revisionOf).reversed());
        for (Path old : revisions.subList(Math.min(KEEP, revisions.size()), revisions.size())) {
            if (active != null && active.startsWith(old.toAbsolutePath().normalize())) {
                continue;
            }
            deleteTree(old);
        }
    }

    private static long revisionOf(Path dir) {
        var m = REVISION_DIR.matcher(dir.getFileName().toString());
        return m.matches() ? Long.parseLong(m.group(1)) : -1;
    }

    private static String checkRelative(String path) {
        if (path == null || path.isBlank() || path.startsWith("/") || path.contains("\\")) {
            throw new StoreException("Not a store path: " + path, StoreException.Kind.BAD_REQUEST);
        }
        for (String part : path.split("/")) {
            if (part.isEmpty() || part.equals(".") || part.equals("..")) {
                throw new StoreException("Not a store path: " + path, StoreException.Kind.BAD_REQUEST);
            }
        }
        return path;
    }

    /** "./grammar_store_cache/…" stays relative, like the "./grammars/…" paths it stands in for. */
    private static String spell(Path path) {
        String s = path.normalize().toString();
        return path.isAbsolute() || s.startsWith(".") ? s : "./" + s;
    }

    private JsonNode post(String path, Object body) throws IOException {
        return send(HttpRequest.newBuilder(URI.create(api + path))
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofByteArray(mapper.writeValueAsBytes(body))));
    }

    private JsonNode send(HttpRequest.Builder request) throws IOException {
        HttpResponse<byte[]> response;
        try {
            response = http.send(request.timeout(Duration.ofSeconds(60)).build(),
                    HttpResponse.BodyHandlers.ofByteArray());
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IOException("Interrupted while reading the grammar store", e);
        } catch (IOException e) {
            throw new IOException("Cannot reach the grammar store at " + api + ": " + e.getMessage(), e);
        }
        if (response.statusCode() != 200) {
            String body = new String(response.body(), StandardCharsets.UTF_8);
            StoreException.Kind kind = switch (response.statusCode()) {
                case 404 -> StoreException.Kind.NOT_FOUND;
                case 410 -> StoreException.Kind.GONE;
                default -> StoreException.Kind.BAD_REQUEST;
            };
            throw new StoreException("Grammar store answered " + response.statusCode() + ": " + body, kind);
        }
        return mapper.readTree(response.body());
    }

    private static String encode(String s) {
        return URLEncoder.encode(s, StandardCharsets.UTF_8);
    }

    static String sha256(byte[] data) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(data));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    private static void deleteTree(Path root) throws IOException {
        if (!Files.exists(root)) {
            return;
        }
        try (Stream<Path> walk = Files.walk(root)) {
            for (Path p : walk.sorted(Comparator.reverseOrder()).toList()) {
                Files.deleteIfExists(p);
            }
        }
    }
}

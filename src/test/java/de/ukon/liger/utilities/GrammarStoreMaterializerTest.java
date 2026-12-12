package de.ukon.liger.utilities;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.*;

/** GrammarStoreMaterializer against a stub of the Redis API's grammar store endpoints. */
public class GrammarStoreMaterializerTest {

    @TempDir
    Path dir;

    private HttpServer server;
    private final ObjectMapper mapper = new ObjectMapper();
    /** path -> bytes, the store's content; revision bumps on every change. */
    private final Map<String, byte[]> files = new LinkedHashMap<>();
    private long revision;
    /** revision -> the files as they were, for each pinned revision. */
    private final Map<Long, Map<String, byte[]>> history = new LinkedHashMap<>();
    /** Served by /read in place of the real content of this path, to fake a race. */
    private String corruptOnRead;
    private int reads;

    @BeforeEach
    void start() throws IOException {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/grammar_store/grammars/snapshot", exchange -> {
            Map<?, ?> body = mapper.readValue(exchange.getRequestBody(), Map.class);
            Object asked = body.get("revision");
            long pinned = asked == null ? revision : ((Number) asked).longValue();
            if (pinned == revision) {
                history.putIfAbsent(pinned, new LinkedHashMap<>(files));
            } else if (!history.containsKey(pinned)) {
                byte[] gone = "{\"detail\":\"not in the history\"}".getBytes();
                exchange.sendResponseHeaders(410, gone.length);
                exchange.getResponseBody().write(gone);
                exchange.close();
                return;
            }
            Map<String, Object> entries = new LinkedHashMap<>();
            history.get(pinned).forEach((p, data) ->
                    entries.put(p, Map.of("sha256", GrammarStoreMaterializer.sha256(data))));
            respond(exchange, Map.of("revision", pinned, "currentRevision", revision, "files", entries));
        });
        server.createContext("/grammar_store/grammars/manifest", exchange -> {
            String query = exchange.getRequestURI().getQuery();
            if (query == null) {
                Map<String, Object> entries = new LinkedHashMap<>();
                files.forEach((p, data) ->
                        entries.put(p, Map.of("sha256", GrammarStoreMaterializer.sha256(data))));
                entries.put("a/gone.lfg", Map.of("deleted", true, "revision", 1));
                respond(exchange, Map.of("revision", revision, "files", entries));
                return;
            }
            long asked = Long.parseLong(query.substring("revision=".length()));
            Map<String, Object> entries = new LinkedHashMap<>();
            history.get(asked).forEach((p, data) ->
                    entries.put(p, Map.of("sha256", GrammarStoreMaterializer.sha256(data))));
            respond(exchange, Map.of("revision", asked, "currentRevision", revision, "files", entries));
        });
        server.createContext("/grammar_store/grammars/read", exchange -> {
            reads++;
            if (exchange.getRequestHeaders().containsKey("Upgrade")) {
                // What uvicorn does with an h2c upgrade offer: the body is lost.
                byte[] refusal = "{\"detail\":\"Field required\"}".getBytes();
                exchange.sendResponseHeaders(422, refusal.length);
                exchange.getResponseBody().write(refusal);
                exchange.close();
                return;
            }
            Map<?, ?> body = mapper.readValue(exchange.getRequestBody(), Map.class);
            Map<String, byte[]> at = body.get("revision") == null ? files
                    : history.get(((Number) body.get("revision")).longValue());
            Map<String, Object> out = new LinkedHashMap<>();
            for (Object p : (List<?>) body.get("paths")) {
                byte[] data = p.equals(corruptOnRead) ? "other".getBytes() : at.get(p);
                boolean text = data.length == 0 || data[0] != 0;
                out.put((String) p, text ? Map.of("text", new String(data, StandardCharsets.UTF_8))
                        : Map.of("base64", Base64.getEncoder().encodeToString(data)));
            }
            respond(exchange, Map.of("files", out));
        });
        server.start();
    }

    @AfterEach
    void stop() {
        server.stop(0);
    }

    private void respond(com.sun.net.httpserver.HttpExchange exchange, Object body) throws IOException {
        byte[] bytes = mapper.writeValueAsBytes(body);
        exchange.getResponseHeaders().add("Content-Type", "application/json");
        exchange.sendResponseHeaders(200, bytes.length);
        try (OutputStream out = exchange.getResponseBody()) {
            out.write(bytes);
        }
    }

    private void put(String path, String text) {
        files.put(path, text.getBytes(StandardCharsets.UTF_8));
        revision++;
    }

    private GrammarStoreMaterializer materializer() {
        // "./cache", unnormalized, like the default "./grammar_store_cache".
        return new GrammarStoreMaterializer("http://127.0.0.1:" + server.getAddress().getPort(), dir.resolve("./cache"));
    }

    @Test
    void writesTheWholeStoreAndPointsAtTheGrammar() throws IOException {
        put("dev/g/main.lfg.glue", "CONFIG\n");
        put("dev/g/lexica/lex.lfg.glue", "LEX\n");
        put("dev/g/liger/g.liger.yaml", "semantics: []\n");
        files.put("dev/g/tok.fst", new byte[]{0, 1, 2, (byte) 255});
        revision++;

        GrammarStoreMaterializer.Result result = materializer().materialize("grammars", "dev/g/main.lfg.glue", null, null);

        Path root = dir.resolve("cache/grammars/r4");
        assertEquals(dir.resolve("./cache/grammars/r4/dev/g/main.lfg.glue").normalize().toString(),
                Path.of(result.grammar()).normalize().toString());
        assertEquals(4, result.revision());
        assertFalse(result.reused());
        assertEquals("LEX\n", Files.readString(root.resolve("dev/g/lexica/lex.lfg.glue")));
        assertEquals("semantics: []\n", Files.readString(root.resolve("dev/g/liger/g.liger.yaml")));
        assertArrayEquals(new byte[]{0, 1, 2, (byte) 255}, Files.readAllBytes(root.resolve("dev/g/tok.fst")));
    }

    @Test
    void reusesARevisionAlreadyOnDisk() throws IOException {
        put("a/main.lfg", "A");
        GrammarStoreMaterializer m = materializer();
        m.materialize("grammars", "a/main.lfg", null, null);
        GrammarStoreMaterializer.Result again = m.materialize("grammars", "a/main.lfg", null, null);
        assertTrue(again.reused());
        assertEquals(1, reads, "the store is read once per revision");
        put("a/main.lfg", "A2");
        GrammarStoreMaterializer.Result next = m.materialize("grammars", "a/main.lfg", null, null);
        assertEquals(2, next.revision());
        assertEquals("A2", Files.readString(Path.of(next.grammar())));
    }

    @Test
    void aStoreChangingMidReadLeavesNothingBehind() throws IOException {
        put("a/main.lfg", "A");
        put("a/other.lfg", "B");
        corruptOnRead = "a/other.lfg";
        GrammarStoreMaterializer.StoreException e = assertThrows(GrammarStoreMaterializer.StoreException.class,
                () -> materializer().materialize("grammars", "a/main.lfg", null, null));
        assertTrue(e.getMessage().contains("changed while it was being read"), e.getMessage());
        try (Stream<Path> left = Files.list(dir.resolve("cache/grammars"))) {
            assertEquals(List.of(), left.toList(), "no revision folder and no temp folder");
        }
    }

    @Test
    void refusesUnknownFilesAndBadPaths() {
        put("a/main.lfg", "A");
        GrammarStoreMaterializer m = materializer();
        GrammarStoreMaterializer.StoreException missing = assertThrows(GrammarStoreMaterializer.StoreException.class,
                () -> m.materialize("grammars", "a/none.lfg", null, null));
        assertEquals(GrammarStoreMaterializer.StoreException.Kind.NOT_FOUND, missing.kind);
        for (String bad : new String[]{"../x.lfg", "/etc/passwd", "a//b.lfg", "a/./b.lfg", ""}) {
            assertThrows(GrammarStoreMaterializer.StoreException.class, () -> m.materialize("grammars", bad, null, null), bad);
        }
        assertThrows(GrammarStoreMaterializer.StoreException.class, () -> m.materialize("../x", "a/main.lfg", null, null));
    }

    @Test
    void prunesOldRevisionsButNotTheActiveOne() throws IOException {
        GrammarStoreMaterializer m = materializer();
        put("a/main.lfg", "v1");
        String first = m.materialize("grammars", "a/main.lfg", null, null).grammar();
        for (int i = 2; i <= 8; i++) {
            put("a/main.lfg", "v" + i);
            m.materialize("grammars", "a/main.lfg", null, first);
        }
        try (Stream<Path> left = Files.list(dir.resolve("cache/grammars"))) {
            assertEquals(List.of("r1", "r4", "r5", "r6", "r7", "r8"),
                    left.map(p -> p.getFileName().toString()).sorted().toList());
        }
    }

    @Test
    void copiesAFolderThatIsNoGrammarAndPinsIt() throws IOException {
        put("ud/en/liger/ud.liger.yaml", "semantics: []\n");
        GrammarStoreMaterializer m = materializer();

        GrammarStoreMaterializer.Result copy = m.copyFiles("grammars", "ud/en", null, null);

        assertTrue(copy.grammar().endsWith("/grammars/r1/ud/en"), copy.grammar());
        assertEquals("semantics: []\n", Files.readString(Path.of(copy.grammar(), "liger/ud.liger.yaml")));
        assertTrue(history.containsKey(1L), "a session that records the revision can be restored");
        assertTrue(m.copyFiles("grammars", "ud/en/liger/ud.liger.yaml", 1L, null).reused());
        assertThrows(GrammarStoreMaterializer.StoreException.class,
                () -> m.copyFiles("grammars", "ud/e", null, null), "a folder, not a prefix of one");
        assertThrows(GrammarStoreMaterializer.StoreException.class,
                () -> m.materialize("grammars", "ud/en", null, null), "a folder is no grammar to load");
    }

    @Test
    void anOlderRevisionIsRestoredWhileTheHistoryHasIt() throws IOException {
        GrammarStoreMaterializer m = materializer();
        put("a/main.lfg", "used");
        GrammarStoreMaterializer.Result used = m.materialize("grammars", "a/main.lfg", null, null);
        put("a/main.lfg", "edited later");
        put("a/new.lfg", "added later");

        GrammarStoreMaterializer.Result restored = m.materialize("grammars", "a/main.lfg", used.revision(), null);
        assertEquals(1, restored.revision());
        assertEquals(3, restored.currentRevision());
        assertEquals("used", Files.readString(Path.of(restored.grammar())));
        assertFalse(Files.exists(Path.of(restored.grammar()).resolveSibling("new.lfg")));

        GrammarStoreMaterializer.StoreException gone = assertThrows(GrammarStoreMaterializer.StoreException.class,
                () -> m.materialize("grammars", "a/main.lfg", 2L, null));
        assertEquals(GrammarStoreMaterializer.StoreException.Kind.GONE, gone.kind);
    }

    private List<String> copies() throws IOException {
        try (Stream<Path> left = Files.list(dir.resolve("cache/grammars"))) {
            return left.map(p -> p.getFileName().toString()).filter(n -> !n.endsWith(".check")).sorted().toList();
        }
    }

    @Test
    void anOldRevisionIsKeptWhenItIsTheOneJustLoaded() throws IOException {
        GrammarStoreMaterializer m = materializer();
        put("a/main.lfg", "v1");
        m.materialize("grammars", "a/main.lfg", null, null);
        for (int i = 2; i <= 8; i++) {
            put("a/main.lfg", "v" + i);
            m.materialize("grammars", "a/main.lfg", null, null);
        }
        assertFalse(copies().contains("r1"));
        // A session restored with r1 while five newer copies are on disk.
        GrammarStoreMaterializer.Result restored = m.materialize("grammars", "a/main.lfg", 1L, null);
        assertEquals("v1", Files.readString(Path.of(restored.grammar())));
    }

    @Test
    void aCheckCopiesTheCurrentRevisionWithoutPinningIt() throws IOException {
        GrammarStoreMaterializer m = materializer();
        put("a/main.lfg", "v1");
        GrammarStoreMaterializer.Result copy = m.copyForCheck("grammars", "a/main.lfg", null, null);
        assertEquals("v1", Files.readString(Path.of(copy.grammar())));
        assertEquals(1, copy.revision());
        assertEquals(Map.of(), history, "nothing pinned");

        // Loading the same revision pins it and reuses the copy.
        assertTrue(m.materialize("grammars", "a/main.lfg", null, null).reused());
        assertEquals(java.util.Set.of(1L), history.keySet());

        GrammarStoreMaterializer.StoreException deleted = assertThrows(GrammarStoreMaterializer.StoreException.class,
                () -> m.copyForCheck("grammars", "a/gone.lfg", null, null));
        assertEquals(GrammarStoreMaterializer.StoreException.Kind.NOT_FOUND, deleted.kind);
    }

    @Test
    void aCheckOfAnOlderRevisionReadsItFromTheHistory() throws IOException {
        GrammarStoreMaterializer m = materializer();
        put("a/main.lfg", "v1");
        history.put(1L, new LinkedHashMap<>(files));
        put("a/main.lfg", "v2");
        GrammarStoreMaterializer.Result copy = m.copyForCheck("grammars", "a/main.lfg", 1L, null);
        assertEquals("v1", Files.readString(Path.of(copy.grammar())));
        assertEquals(2, copy.currentRevision());
        assertEquals(java.util.Set.of(1L), history.keySet());
    }

    @Test
    void checksNeverPushALoadedCopyOut() throws IOException {
        GrammarStoreMaterializer m = materializer();
        put("a/main.lfg", "v1");
        m.materialize("grammars", "a/main.lfg", null, null);
        for (int i = 2; i <= 9; i++) {
            put("a/main.lfg", "v" + i);
            m.copyForCheck("grammars", "a/main.lfg", null, null);
        }
        assertEquals(List.of("r1", "r8", "r9"), copies());
        // Loaded, a checked copy counts as a loaded one.
        m.materialize("grammars", "a/main.lfg", null, null);
        for (int i = 10; i <= 12; i++) {
            put("a/main.lfg", "v" + i);
            m.copyForCheck("grammars", "a/main.lfg", null, null);
        }
        assertEquals(List.of("r1", "r11", "r12", "r9"), copies());
    }
}

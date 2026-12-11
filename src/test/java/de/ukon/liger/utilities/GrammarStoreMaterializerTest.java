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
    /** Served by /read in place of the real content of this path, to fake a race. */
    private String corruptOnRead;
    private int reads;

    @BeforeEach
    void start() throws IOException {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/grammar_store/grammars/manifest", exchange -> {
            Map<String, Object> entries = new LinkedHashMap<>();
            files.forEach((p, data) -> entries.put(p, Map.of("sha256", GrammarStoreMaterializer.sha256(data))));
            entries.put("gone.lfg", Map.of("deleted", true, "revision", 1));
            respond(exchange, Map.of("revision", revision, "files", entries));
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
            Map<String, Object> out = new LinkedHashMap<>();
            for (Object p : (List<?>) body.get("paths")) {
                byte[] data = p.equals(corruptOnRead) ? "other".getBytes() : files.get(p);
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

        GrammarStoreMaterializer.Result result = materializer().materialize("grammars", "dev/g/main.lfg.glue", null);

        Path root = dir.resolve("cache/grammars/r4");
        assertEquals(dir.resolve("./cache/grammars/r4/dev/g/main.lfg.glue").normalize().toString(),
                Path.of(result.grammar()).normalize().toString());
        assertEquals(4, result.revision());
        assertFalse(result.reused());
        assertEquals("LEX\n", Files.readString(root.resolve("dev/g/lexica/lex.lfg.glue")));
        assertEquals("semantics: []\n", Files.readString(root.resolve("dev/g/liger/g.liger.yaml")));
        assertArrayEquals(new byte[]{0, 1, 2, (byte) 255}, Files.readAllBytes(root.resolve("dev/g/tok.fst")));
        assertFalse(Files.exists(root.resolve("gone.lfg")), "tombstones are not written");
    }

    @Test
    void reusesARevisionAlreadyOnDisk() throws IOException {
        put("a/main.lfg", "A");
        GrammarStoreMaterializer m = materializer();
        m.materialize("grammars", "a/main.lfg", null);
        GrammarStoreMaterializer.Result again = m.materialize("grammars", "a/main.lfg", null);
        assertTrue(again.reused());
        assertEquals(1, reads, "the store is read once per revision");
        put("a/main.lfg", "A2");
        GrammarStoreMaterializer.Result next = m.materialize("grammars", "a/main.lfg", null);
        assertEquals(2, next.revision());
        assertEquals("A2", Files.readString(Path.of(next.grammar())));
    }

    @Test
    void aStoreChangingMidReadLeavesNothingBehind() throws IOException {
        put("a/main.lfg", "A");
        put("a/other.lfg", "B");
        corruptOnRead = "a/other.lfg";
        GrammarStoreMaterializer.StoreException e = assertThrows(GrammarStoreMaterializer.StoreException.class,
                () -> materializer().materialize("grammars", "a/main.lfg", null));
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
                () -> m.materialize("grammars", "a/none.lfg", null));
        assertTrue(missing.notFound);
        assertThrows(GrammarStoreMaterializer.StoreException.class, () -> m.materialize("grammars", "gone.lfg", null));
        for (String bad : new String[]{"../x.lfg", "/etc/passwd", "a//b.lfg", "a/./b.lfg", ""}) {
            assertThrows(GrammarStoreMaterializer.StoreException.class, () -> m.materialize("grammars", bad, null), bad);
        }
        assertThrows(GrammarStoreMaterializer.StoreException.class, () -> m.materialize("../x", "a/main.lfg", null));
    }

    @Test
    void prunesOldRevisionsButNotTheActiveOne() throws IOException {
        GrammarStoreMaterializer m = materializer();
        put("a/main.lfg", "v1");
        String first = m.materialize("grammars", "a/main.lfg", null).grammar();
        for (int i = 2; i <= 8; i++) {
            put("a/main.lfg", "v" + i);
            m.materialize("grammars", "a/main.lfg", first);
        }
        try (Stream<Path> left = Files.list(dir.resolve("cache/grammars"))) {
            assertEquals(List.of("r1", "r4", "r5", "r6", "r7", "r8"),
                    left.map(p -> p.getFileName().toString()).sorted().toList());
        }
    }
}

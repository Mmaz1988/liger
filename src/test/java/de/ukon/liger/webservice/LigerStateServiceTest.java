package de.ukon.liger.webservice;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.sun.net.httpserver.HttpServer;
import de.ukon.liger.analysis.lexicon.LexiconRegistry;
import de.ukon.liger.utilities.LoadedGrammar;
import de.ukon.liger.utilities.XLEStarter;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

/** A restarted LiGER against a stub of the storage API: one store at r7, whose history holds r5 too. */
class LigerStateServiceTest {

    private static final String GRAMMAR = "dev/g.lfg.glue";
    private static final String CONFIG = "dev/liger/g.liger.yaml";
    private static final Map<String, String> FILES = Map.of(
            GRAMMAR, "DEMO ENGLISH CONFIG (1.0)\n----\n",
            CONFIG, "semantics:\n  - r.liger\nlexica:\n  - d.txt\n",
            "dev/liger/r.liger", "#a SUBJ #b ==> #a X 'y'.\n",
            "dev/liger/d.txt", ">d\n***\n#L\nx\n");

    @TempDir
    Path dir;
    private final ObjectMapper mapper = new ObjectMapper();
    private HttpServer server;
    private String record = "null";
    private int status = 200;

    @BeforeEach
    void start() throws IOException {
        LoadedGrammar.clear();
        LexiconRegistry.resetToDefault();
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/", exchange -> {
            String path = exchange.getRequestURI().getPath();
            byte[] body = exchange.getRequestBody().readAllBytes();
            Object answer = Map.of();
            int code = status;
            if (path.equals("/liger_state/mine")) {
                if (exchange.getRequestMethod().equals("PUT") && code == 200) {
                    record = new String(body, StandardCharsets.UTF_8);
                }
                answer = mapper.readTree("{\"state\":" + record + "}");
            } else if (path.endsWith("/snapshot")) {
                long asked = mapper.readTree(body).path("revision").asLong(7);
                code = asked == 7 || asked == 5 ? 200 : 410;
                Map<String, Object> entries = new LinkedHashMap<>();
                FILES.forEach((file, text) -> entries.put(file, Map.of("sha256", sha256(text))));
                answer = Map.of("revision", asked, "currentRevision", 7, "files", entries);
            } else if (path.endsWith("/read")) {
                Map<String, Object> texts = new LinkedHashMap<>();
                FILES.forEach((file, text) -> texts.put(file, Map.of("text", text)));
                answer = Map.of("files", texts);
            }
            byte[] bytes = mapper.writeValueAsBytes(answer);
            exchange.sendResponseHeaders(code, bytes.length);
            exchange.getResponseBody().write(bytes);
            exchange.close();
        });
        server.start();
    }

    @AfterEach
    void stop() {
        server.stop(0);
        LoadedGrammar.clear();
        LexiconRegistry.resetToDefault();
    }

    private static String sha256(String text) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256")
                    .digest(text.getBytes(StandardCharsets.UTF_8)));
        } catch (java.security.NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    /** A LiGER just started: another cache folder, as in a new container. */
    private LigerStateService restarted(String cache) {
        LoadedGrammar.clear();
        LexiconRegistry.resetToDefault();
        return new LigerStateService("http://127.0.0.1:" + server.getAddress().getPort(), "mine", dir.resolve(cache));
    }

    private String file(String cache, int revision, String path) {
        return dir.resolve(cache).resolve("grammars/r" + revision).resolve(path).toString();
    }

    private static String stored(int revision) {
        return "{\"grammar\":{\"store\":\"grammars\",\"path\":\"" + GRAMMAR + "\",\"revision\":" + revision
                + "},\"rules\":{\"store\":\"grammars\",\"path\":\"" + CONFIG + "\",\"revision\":" + revision + "}}";
    }

    @Test
    void aRestartedLigerHasItsGrammarAndLexicaBack() throws IOException {
        LigerStateService before = restarted("one");
        before.restore();
        assertEquals(LoadedGrammar.NOT_YET, LoadedGrammar.message());
        before.grammarLoaded(file("one", 5, GRAMMAR));
        before.rulesLoaded(file("one", 5, CONFIG));
        before.save();
        assertEquals(mapper.readTree(stored(5)), mapper.readTree(record));

        restarted("two").restore();
        assertEquals(file("two", 5, GRAMMAR), LoadedGrammar.path());
        assertNull(LoadedGrammar.message());
        assertEquals(1, LexiconRegistry.activePaths().size());
        assertTrue(LexiconRegistry.activePaths().get(0).toString().contains("two"));
    }

    @Test
    void aRevisionNoLongerInTheHistoryIsReplacedByTheCurrentOneAndSaidSo() throws IOException {
        record = stored(3);
        restarted("one").restore();
        assertEquals(file("one", 7, GRAMMAR), LoadedGrammar.path());
        assertTrue(LoadedGrammar.message().contains("r3"), LoadedGrammar.message());
    }

    @Test
    void aGrammarThatIsGoneLeavesNoneWithTheReason() throws IOException {
        record = "{\"grammar\":{\"path\":\"/gone/g.lfg\"},\"rules\":null}";
        restarted("one").restore();
        assertNull(LoadedGrammar.path());
        assertTrue(LoadedGrammar.message().contains("/gone/g.lfg"), LoadedGrammar.message());
    }

    @Test
    void whatAClientLoadsFirstStays() throws IOException {
        record = stored(5);
        LigerStateService liger = restarted("one");
        String own = Files.writeString(dir.resolve("own.lfg"), "x").toString();
        XLEStarter.load(own);
        liger.grammarLoaded(own);
        liger.restore();
        liger.save();
        assertEquals(own, LoadedGrammar.path());
        JsonNode saved = mapper.readTree(record);
        assertEquals(own, saved.path("grammar").path("path").asText());
        assertEquals(CONFIG, saved.path("rules").path("path").asText());
    }

    @Test
    void anApiThatDoesNotAnswerIsAskedAgain() throws IOException {
        record = stored(5);
        status = 404;  // an API from before this record
        LigerStateService liger = restarted("one");
        assertThrows(IOException.class, liger::restore);
        status = 200;
        liger.restore();
        assertEquals(file("one", 5, GRAMMAR), LoadedGrammar.path());

        status = 500;
        liger.grammarLoaded("/another.lfg");
        assertThrows(IOException.class, liger::save);
        status = 200;
        liger.save();
        assertEquals("/another.lfg", mapper.readTree(record).path("grammar").path("path").asText());
    }
}

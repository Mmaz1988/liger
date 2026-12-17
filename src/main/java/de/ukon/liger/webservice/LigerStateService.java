package de.ukon.liger.webservice;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import de.ukon.liger.analysis.config.LigerConfigException;
import de.ukon.liger.analysis.config.LigerConfigLoader;
import de.ukon.liger.analysis.lexicon.LexiconRegistry;
import de.ukon.liger.utilities.GrammarStoreMaterializer;
import de.ukon.liger.utilities.LoadedGrammar;
import de.ukon.liger.utilities.XLEStarter;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Service;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;

/**
 * Keeps what this LiGER has loaded -- its XLE grammar, and the rule set whose lexica are active --
 * in the storage API, and loads it again at start-up (xleplusglue docs/plans/INSTALLER_PLAN.md,
 * Stage 2). The record is this LiGER's own, under {@code LIGER_NAME}: sessions keep theirs.
 *
 * <p>One background thread talks to the storage API, first to restore, then to save each change,
 * and retries until the API answers: LiGER may start before it, and a load succeeds without it.
 * Nothing is saved before the restore is settled, so a half-restored state never replaces the
 * record; and what a client loads meanwhile is not overwritten by the restore.
 */
@Service
public class LigerStateService {

    private static final Logger LOGGER = LoggerFactory.getLogger(LigerStateService.class);
    private static final long RETRY_MS = 5000;

    /** A loaded file: in a grammar store ({@code store}, {@code revision}), else on disk. */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    @JsonIgnoreProperties(ignoreUnknown = true)
    public record LoadedFile(String store, String path, Long revision) {
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record State(LoadedFile grammar, LoadedFile rules) {
    }

    private final String api;
    private final String name;
    private final Path cacheRoot;
    private final GrammarStoreMaterializer store;
    private final HttpClient http = HttpClient.newBuilder().version(HttpClient.Version.HTTP_1_1)
            .connectTimeout(Duration.ofSeconds(10)).build();
    private final ObjectMapper mapper = new ObjectMapper();

    private LoadedFile grammar;
    private LoadedFile rules;
    private boolean unsaved;
    private boolean restored;

    @Autowired
    public LigerStateService() {
        this(GrammarStoreMaterializer.defaultApi(), nameFrom(System.getenv("LIGER_NAME")),
                GrammarStoreMaterializer.defaultCacheRoot());
    }

    LigerStateService(String api, String name, Path cacheRoot) {
        this.api = api;
        this.name = name;
        this.cacheRoot = cacheRoot;
        this.store = new GrammarStoreMaterializer(api, cacheRoot);
    }

    private static String nameFrom(String variable) {
        return variable == null || variable.isBlank() ? "default" : variable;
    }

    @EventListener(ApplicationReadyEvent.class)
    public void start() {
        LoadedGrammar.remark("LiGER is still looking up the grammar it had loaded.");
        Thread thread = new Thread(this::run, "liger-state");
        thread.setDaemon(true);
        thread.start();
    }

    public void grammarLoaded(String path) {
        changed(fileOf(path), null);
    }

    public void rulesLoaded(String path) {
        changed(null, fileOf(path));
    }

    private synchronized void changed(LoadedFile newGrammar, LoadedFile newRules) {
        grammar = newGrammar == null ? grammar : newGrammar;
        rules = newRules == null ? rules : newRules;
        unsaved = true;
        notifyAll();
    }

    private void run() {
        boolean reported = false;
        while (true) {
            boolean failed = false;
            try {
                if (!restored) {
                    restore();
                }
                save();
                reported = false;
            } catch (IOException | RuntimeException e) {
                failed = true;
                if (!reported) {
                    LOGGER.warn("Cannot {} what LiGER has loaded; trying again every {} s: {}",
                            restored ? "save" : "restore", RETRY_MS / 1000, e.getMessage());
                    reported = true;
                }
                if (!restored && LoadedGrammar.path() == null) {
                    LoadedGrammar.remark("LiGER is waiting for the storage API at " + api
                            + " to look up the grammar it had loaded (" + e.getMessage() + ").");
                }
            }
            synchronized (this) {
                try {
                    if (failed) {
                        wait(RETRY_MS);
                    } else {
                        while (!unsaved) {
                            wait();
                        }
                    }
                } catch (InterruptedException e) {
                    return;
                }
            }
        }
    }

    /** Loads the record's grammar and rule set, each unless a client has loaded one meanwhile.
     *  Throws when it is worth trying again; what is gone for good is said in the message. */
    void restore() throws IOException {
        JsonNode record = request("GET", null).path("state");
        State state = record.isNull() || record.isMissingNode() ? new State(null, null)
                : mapper.treeToValue(record, State.class);

        List<String> remarks = new ArrayList<>();
        if (state.grammar() != null && !has(true)) {
            try {
                String path = onDisk(state.grammar(), "grammar", false, remarks);
                synchronized (this) {
                    if (grammar == null && LoadedGrammar.path() == null) {
                        XLEStarter.load(path);
                        grammar = fileOf(path);
                        LOGGER.info("Loaded the grammar LiGER had before: {}", path);
                    }
                }
            } catch (GrammarStoreMaterializer.StoreException | IllegalArgumentException e) {
                orRetry(e);
                remarks.add("The grammar LiGER had loaded cannot be loaded again: " + e.getMessage());
            }
        }
        if (state.rules() != null && !has(false)) {
            try {
                String path = onDisk(state.rules(), "rule set", true, remarks);
                synchronized (this) {
                    if (rules == null) {
                        LexiconRegistry.setActive(LigerConfigLoader.resolve(Paths.get(path)).lexica());
                        rules = fileOf(path);
                    }
                }
            } catch (GrammarStoreMaterializer.StoreException | LigerConfigException e) {
                orRetry(e);
                remarks.add("The lexica of the rule set LiGER had loaded are not active: " + e.getMessage());
            }
        }
        synchronized (this) {
            restored = true;
            if (grammar == null && remarks.isEmpty()) {
                LoadedGrammar.remark(LoadedGrammar.NOT_YET);
            } else if (!remarks.isEmpty()) {
                remarks.forEach(LOGGER::warn);
                LoadedGrammar.remark(String.join(" ", remarks));
            }
        }
    }

    private synchronized boolean has(boolean aGrammar) {
        return (aGrammar ? grammar : rules) != null;
    }

    /** A store that changed while it was read, or an API that answered with an error, may do
     *  better next time; a file that is not there will not. */
    private static void orRetry(RuntimeException e) {
        if (e instanceof GrammarStoreMaterializer.StoreException refused
                && refused.kind == GrammarStoreMaterializer.StoreException.Kind.BAD_REQUEST) {
            throw e;
        }
    }

    private String onDisk(LoadedFile file, String what, boolean aRuleSet, List<String> remarks) throws IOException {
        if (file.store() == null) {
            return file.path();
        }
        try {
            return copy(file, file.revision(), aRuleSet);
        } catch (GrammarStoreMaterializer.StoreException e) {
            if (e.kind != GrammarStoreMaterializer.StoreException.Kind.GONE) {
                throw e;
            }
            String path = copy(file, null, aRuleSet);
            remarks.add("The " + what + " LiGER had loaded (" + file.path() + ", r" + file.revision()
                    + ") is no longer in the store's history; the current revision is loaded instead.");
            return path;
        }
    }

    private String copy(LoadedFile file, Long revision, boolean aRuleSet) throws IOException {
        return (aRuleSet ? store.copyFiles(file.store(), file.path(), revision, LoadedGrammar.path())
                : store.materialize(file.store(), file.path(), revision, LoadedGrammar.path())).grammar();
    }

    /** Writes the state if it changed since the last save. */
    void save() throws IOException {
        State state;
        synchronized (this) {
            if (!unsaved) {
                return;
            }
            state = new State(grammar, rules);
            unsaved = false;
        }
        try {
            request("PUT", state);
        } catch (IOException | RuntimeException e) {
            synchronized (this) {
                unsaved = true;
            }
            throw e;
        }
    }

    /** {@code path} as a store file when it lies in a store copy: the copy may be gone, or be
     *  somewhere else, when the record is read. */
    LoadedFile fileOf(String path) {
        Path root = cacheRoot.toAbsolutePath().normalize();
        Path file = Paths.get(path).toAbsolutePath().normalize();
        if (file.startsWith(root)) {
            Path inCache = root.relativize(file);
            if (inCache.getNameCount() > 2 && inCache.getName(1).toString().matches("r\\d+")) {
                return new LoadedFile(inCache.getName(0).toString(),
                        inCache.subpath(2, inCache.getNameCount()).toString().replace('\\', '/'),
                        Long.valueOf(inCache.getName(1).toString().substring(1)));
            }
        }
        return new LoadedFile(null, path, null);
    }

    private JsonNode request(String method, Object body) throws IOException {
        HttpRequest request = HttpRequest.newBuilder(URI.create(api + "/liger_state/" + name))
                .timeout(Duration.ofSeconds(20)).header("Content-Type", "application/json")
                .method(method, body == null ? HttpRequest.BodyPublishers.noBody()
                        : HttpRequest.BodyPublishers.ofByteArray(mapper.writeValueAsBytes(body))).build();
        HttpResponse<byte[]> response;
        try {
            response = http.send(request, HttpResponse.BodyHandlers.ofByteArray());
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IOException("interrupted", e);
        } catch (IOException e) {
            throw new IOException("not reachable: " + e.getMessage(), e);
        }
        if (response.statusCode() != 200) {
            throw new IOException("it answered " + response.statusCode() + " for " + request.uri()
                    + (response.statusCode() == 404 ? "; it may be older than this LiGER" : ""));
        }
        return mapper.readTree(response.body());
    }
}

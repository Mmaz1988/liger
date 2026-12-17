package de.ukon.liger.syntax.xle;

import de.ukon.liger.semantics.GlueSemanticsParser;
import de.ukon.liger.utilities.HelperMethods;
import de.ukon.liger.utilities.PathVariables;
import de.ukon.liger.utilities.VariableHandler;
import de.ukon.liger.utilities.XLEStarter;
import de.ukon.liger.webservice.rest.dtos.LigerLexicalEdge;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.TimeUnit;
import java.util.stream.Collectors;

/**
 * Asks XLE for the lexical edges of a sentence: how the grammar's tokenizer and morphology read
 * each word, and which readings a lexicon entry matched. One XLE process per question, as for a
 * parse, in a working directory of its own (XLE runs an {@code xlerc} it finds in its own).
 */
public final class XLELexicalEdges {

    private static final int TIMEOUT_SECONDS = 60;
    private static final int MESSAGE_LINES = 12;

    /** XLE could not load the grammar; the message is XLE's. */
    public static class GrammarNotLoaded extends RuntimeException {
        GrammarNotLoaded(String message) {
            super(message);
        }
    }

    private XLELexicalEdges() {
    }

    /** {@code grammar}: a main .lfg or .lfg.glue file (converted first). Needs XLE's paths read
     *  ({@code new XLEStarter()}). One at a time: two XLEs would build a new copy's index
     *  ({@code .fileindexdir}) at once. */
    public static synchronized List<LigerLexicalEdge> of(String grammar, String sentence) throws IOException {
        if (grammar.endsWith(".glue")) {
            grammar = new GlueSemanticsParser(new VariableHandler()).convertGlueGrammar(grammar);
        }
        Path main = Paths.get(grammar).toAbsolutePath().normalize();
        Path tmp = Paths.get(PathVariables.workingDirectory, "tmp").toAbsolutePath().normalize();
        Files.createDirectories(tmp);
        Path workDir = Files.createTempDirectory(tmp, "edges-");
        try {
            String output = run(XLEStarter.writeLexicalEdgesScript(workDir, main.toString(), sentence), workDir);
            Path edges = workDir.resolve(XLEStarter.LEXICAL_EDGES_FILE);
            if (!Files.exists(edges)) {
                throw new GrammarNotLoaded(loadMessage(output, main));
            }
            return parse(Files.readString(edges));
        } finally {
            XLEoperator.deleteWorkDir(workDir);
        }
    }

    /** One edge per line: handle, label, is_surface, surface, lexentry_found, unknown. */
    static List<LigerLexicalEdge> parse(String dump) {
        List<LigerLexicalEdge> edges = new ArrayList<>();
        for (String line : dump.split("\\R")) {
            String[] field = line.split("\t", -1);
            if (field.length != 6) {
                continue;
            }
            edges.add(new LigerLexicalEdge(field[0], field[1], field[2].equals("T"), field[3].trim(),
                    field[4].equals("T"), field[5].equals("T")));
        }
        return edges;
    }

    /** What XLE said from loading the grammar on, without its banner, naming files as they are
     *  named beside the main file. */
    static String loadMessage(String output, Path main) {
        String folder = main.getParent() + File.separator;
        int start = output.indexOf("loading ");
        String message = (start < 0 ? output : output.substring(start)).lines()
                .map(String::strip)
                .filter(line -> !line.isEmpty())
                .limit(MESSAGE_LINES)
                .collect(Collectors.joining("\n"))
                .replace(folder, "");
        return message.isEmpty() ? "XLE could not load " + main.getFileName() : message;
    }

    /** Runs an XLE script to its end and returns what it printed. */
    static String run(Path script, Path workDir) throws IOException {
        Path log = workDir.resolve("xle.log");
        ProcessBuilder builder = XLEStarter.operatingSystem == XLEStarter.OS.WINDOWS
                ? new ProcessBuilder("wsl", HelperMethods.formatWslString(script.toString()))
                : new ProcessBuilder(script.toString());
        Process process = builder.directory(workDir.toFile())
                .redirectErrorStream(true)
                .redirectOutput(log.toFile())  // a pipe nobody reads could block XLE
                .start();
        process.getOutputStream().close();
        try {
            if (!process.waitFor(TIMEOUT_SECONDS, TimeUnit.SECONDS)) {
                throw new IOException("XLE did not answer within " + TIMEOUT_SECONDS + " seconds");
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IOException("Interrupted while waiting for XLE", e);
        } finally {
            process.descendants().forEach(ProcessHandle::destroyForcibly);  // XLE, under the script
            process.destroyForcibly();
        }
        // ISO-8859-1: XLE's log can hold bytes that are no UTF-8, which readString would refuse.
        return Files.readString(log, StandardCharsets.ISO_8859_1);
    }
}

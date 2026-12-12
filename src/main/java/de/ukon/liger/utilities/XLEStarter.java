package de.ukon.liger.utilities;

import de.ukon.liger.semantics.GlueSemanticsParser;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileReader;
import java.io.IOException;
import java.nio.file.Paths;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.StandardCopyOption;
import java.nio.file.Path;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.List;

public class XLEStarter {

    public enum OS {
        WINDOWS, LINUX, MAC, SOLARIS, UNKNOWN
    }

    ;

    public static String xlePath;
    public String grammarPath;
    public static OS operatingSystem;

    public boolean isGlue;

    /** The grammar as it was loaded (xle_paths.txt), before {@link #generateXLEStarterFile()}
     *  converts a {@code .glue} grammar: what a client selected and a session stores. */
    public String loadedGrammarPath;

    private final static Logger LOGGER = LoggerFactory.getLogger(XLEStarter.class);

    public XLEStarter(String xlePath, String grammarPath, OS operatingSystem) {
        this.xlePath = xlePath;
        this.grammarPath = grammarPath;
        this.operatingSystem = operatingSystem;
    }

    public XLEStarter() {
        initiateFromFile();
    }

    public void initiateFromFile() {
        //Open file and read in the paths
        File f = new File(Paths.get(PathVariables.workingDirectory, "xle_paths.txt").toString());

        try {
            BufferedReader br = new BufferedReader(new FileReader(f));
            String line;
            int i = 0;
            while ((line = br.readLine()) != null) {
                if (i == 0) {
                    String[] lineOne = line.split("=");
                    xlePath = lineOne[1].replace("\"", "");
                }
                if (i == 1) {
                    String[] lineTwo = line.split("=");
                    grammarPath = lineTwo[1].replace("\"", "");
                }
                if (i == 2) {
                    String[] lineThree = line.split("=");
                    String osString = lineThree[1].replace("\"", "");
                    if (osString.equalsIgnoreCase("windows")) {
                        operatingSystem = OS.WINDOWS;
                    } else if (osString.equalsIgnoreCase("mac")) {
                        operatingSystem = OS.MAC;
                    } else {
                        operatingSystem = OS.LINUX;
                    }

                }
                i++;
            }
            br.close();
        } catch (Exception e) {
            throw new RuntimeException(e);
        }

        LOGGER.debug("Initialized paths...");

    }


    /** The XLE program the scripts would run, or null when there is none: in {@code folder}/bin
     *  first, then on {@code searchPath}, as {@link #scriptHeader()} sets PATH. Not started. */
    static Path findXle(String folder, String searchPath) {
        List<String> folders = new ArrayList<>();
        if (folder != null && !folder.isBlank()) {
            folders.add(folder + "/bin");
        }
        if (searchPath != null) {
            folders.addAll(List.of(searchPath.split(File.pathSeparator)));
        }
        for (String candidate : folders) {
            Path xle = candidate.isBlank() ? null : Paths.get(candidate, "xle");
            if (xle != null && Files.isRegularFile(xle) && Files.isExecutable(xle)) {
                return xle;
            }
        }
        return null;
    }

    /** Whether XLE is installed where the scripts look for it; null on Windows, where it is
     *  inside WSL and looking would mean starting that. */
    public Boolean xleFound() {
        return operatingSystem == OS.WINDOWS ? null : findXle(xlePath, System.getenv("PATH")) != null;
    }

    /** The grammar the last {@link #generateXLEStarterFile()} resolved (a {@code .glue} grammar's
     *  converted {@code .lfg}), which every parse script uses. The loaded grammar is LiGER-wide
     *  state already (xle_paths.txt), so one value serves every request. */
    private static volatile String activeGrammarPath;

    /** The environment every XLE script sets up. */
    private static String scriptHeader() {
        StringBuilder sb = new StringBuilder();
        sb.append("#!/bin/bash\n");
        sb.append("export XLEPATH=").append(xlePath).append("\n");
        sb.append("export PATH=${XLEPATH}/bin:$PATH\n");
        sb.append("export DYLD_LIBRARY_PATH=$XLEPATH/lib:$XLEPATH/bin/sp-3.12.7\n");
        sb.append("export LD_LIBRARY_PATH=${XLEPATH}/lib\n");
        sb.append("export LD_LIBRARY_PATH=${XLEPATH}/lib:$LD_LIBRARY_PATH\n");
        sb.append("export DYLD_LIBRARY_PATH=${XLEPATH}/lib:$DYLD_LIBRARY_PATH\n");
        sb.append("\n");
        sb.append("export TCL_LIBRARY=${XLEPATH}/tcl/scripts/tcl\n");
        sb.append("export TCLLIBPATH=${XLEPATH}/tcl/scripts/tcl\n");
        sb.append("export TKLIBPATH=${XLEPATH}/tcl/scripts/tk\n");
        sb.append("export TK_LIBRARY=${XLEPATH}/tcl/scripts/tk\n");
        sb.append("\n");
        return sb.toString();
    }

    private static String scriptPath(Path path) {
        String p = path.toString();
        return operatingSystem == OS.WINDOWS ? HelperMethods.formatWslString(p) : p;
    }

    /** Writes an executable script. Made executable in-process: the former
     *  {@code Runtime.exec("chmod +x ...")} ran asynchronously, so a script could be started
     *  before it was executable. */
    private static Path writeScript(Path file, String content) throws IOException {
        Files.writeString(file, content);
        if (operatingSystem == OS.WINDOWS) {
            try {
                new ProcessBuilder("wsl", "chmod", "+x", HelperMethods.formatWslString(file.toFile().getCanonicalPath()))
                        .start().waitFor();
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new IOException("Interrupted while making " + file + " executable", e);
            }
        } else if (!file.toFile().setExecutable(true)) {
            throw new IOException("Could not make " + file + " executable");
        }
        return file;
    }

    /*
    Example command: xle -noTk -e "unpack-prolog-graph fschart2 100; exit"
     */

    /** The script that unpacks {@code fsPath}'s packed f-structures, written into {@code workDir}:
     *  one per parse, so concurrent parses do not overwrite each other's script. */
    public static Path writeUnpackScript(Path workDir, String fsPath, String noOfSolutions) throws IOException {
        String command = "xle -noTk -e \"unpack-prolog-graph " + fsPath + " " + noOfSolutions + "; exit\"";
        Path file = writeScript(workDir.resolve("xle-unpack.sh"), scriptHeader() + command);
        LOGGER.debug("Generated xle-unpack.sh at " + file);
        return file;
    }

    /**
     * Resolves the grammar to parse with (converting a {@code .glue} grammar) and makes it the one
     * {@link #writeParseScript} uses. The script itself is no longer written here: a single
     * tmp/xlebash.sh, tmp/testfile.lfg and tmp/parser_output were shared by every request, so
     * concurrent parses read each other's output.
     */
    public void generateXLEStarterFile() throws IOException {
        loadedGrammarPath = grammarPath;
        useGlueGrammar();
        activeGrammarPath = grammarPath;
    }

    // xle -noTk -e "create-parser /mnt/d/Resources/english_pargram/index/main.lfg; parse-testfile testfile.lfg -outputPrefix parser_output/sentence; exit"

    /** The script that parses {@code workDir}/testfile.lfg into {@code workDir}/parser_output,
     *  with the grammar {@link #generateXLEStarterFile()} resolved. */
    public static Path writeParseScript(Path workDir) throws IOException {
        return writeParseScript(workDir, false);
    }

    /** Written by the parse script with {@code printSolutions}: the last sentence's solution
     *  count as XLE counts it ({@code count_solutions}, made optimal). */
    public static final String SOLUTION_COUNT_FILE = "solution-count.txt";
    /** Written by the parse script with {@code printSolutions}: every solution of the last
     *  sentence, printed by {@code print-solutions -prolog} -- only when XLE counts more than
     *  one. */
    public static final String SOLUTIONS_FILE = "solutions.txt";

    /**
     * The parse script, as {@link #writeParseScript(Path)}; with {@code printSolutions} it also
     * counts the last sentence's solutions into {@link #SOLUTION_COUNT_FILE} and, for more than
     * one, prints every solution in the same XLE session ({@code print-solutions -prolog}) into
     * {@link #SOLUTIONS_FILE}, both in parser_output. The caller keeps as many as it wants.
     *
     * The solutions are printed from the parse's own chart: XLE's {@code unpack-prolog-graph}
     * first reads the packed Prolog file back ({@code read_prolog_graph}), and that read-back
     * drops facts (an adjective's RESOURCE with glue-basic-semparser.lfg, xleplusglue
     * docs/bug_reports/prolog_mcs_lost_in_xle_unpack.md). It also saves the second XLE process.
     */
    public static Path writeParseScript(Path workDir, boolean printSolutions) throws IOException {
        String grammar = activeGrammarPath;
        if (grammar == null) {
            throw new IllegalStateException("No grammar resolved: call generateXLEStarterFile() first");
        }
        if (operatingSystem == OS.WINDOWS) {
            grammar = HelperMethods.formatWslString(grammar);
        }
        Path output = workDir.resolve("parser_output");
        StringBuilder tcl = new StringBuilder()
                .append("set timeout 5\n")
                .append("create-parser {").append(grammar).append("}\n")
                .append("parse-testfile {").append(scriptPath(workDir.resolve("testfile.lfg")))
                .append("} -outputPrefix {").append(scriptPath(output.resolve("sentence"))).append("}\n");
        if (printSolutions) {
            tcl.append("set count [optimal-count [count_solutions $defaultparser]]\n")
                    .append("set countFile [open {").append(scriptPath(output.resolve(SOLUTION_COUNT_FILE)))
                    .append("} w]\n")
                    .append("puts $countFile $count\n")
                    .append("close $countFile\n")
                    .append("if {[string is integer -strict $count] && $count > 1} {\n")
                    .append("    print-solutions -prolog {").append(scriptPath(output.resolve(SOLUTIONS_FILE)))
                    .append("} {}\n")
                    .append("}\n");
        }
        Path tclFile = workDir.resolve("parse.tcl");
        Files.writeString(tclFile, tcl.toString());
        String command = "xle -noTk -e \"source {" + scriptPath(tclFile) + "}; exit\"\n";
        Path file = writeScript(workDir.resolve("xlebash.sh"), scriptHeader() + command);
        LOGGER.debug("Generated xlebash.sh at " + file);
        return file;
    }


    /** Written by the lexical-edge script: one tab-separated line per edge. Missing when XLE
     *  could not load the grammar. */
    public static final String LEXICAL_EDGES_FILE = "lexical-edges.txt";

    /**
     * The script that parses one sentence with {@code grammar} (an XLE-loadable .lfg) and writes
     * the chart's lexical edges to {@code workDir}/{@link #LEXICAL_EDGES_FILE}. Unlike
     * {@link #writeParseScript(Path)} it names its grammar: it never uses or changes the loaded one.
     */
    public static Path writeLexicalEdgesScript(Path workDir, String grammar, String sentence) throws IOException {
        String tcl = "set timeout 5\n"
                + "set chart [create-parser " + tclQuote(operatingSystem == OS.WINDOWS
                        ? HelperMethods.formatWslString(grammar) : grammar) + "]\n"
                + "if {$chart eq \"\"} { exit }\n"
                + "parse-sentence " + tclQuote(sentence) + " $chart\n"
                + "set out [open " + tclQuote(scriptPath(workDir.resolve(LEXICAL_EDGES_FILE))) + " w]\n"
                + "fconfigure $out -encoding utf-8\n"
                + "foreach e [get_lexical_edges $chart] {\n"
                + "  puts $out \"$e\\t[get-label $e]\\t[get_field $e is_surface]\\t[get_field $e surface]"
                + "\\t[get_field $e lexentry_found]\\t[get_field $e unknown]\"\n"
                + "}\n"
                + "close $out\n";
        Path tclFile = workDir.resolve("lexical-edges.tcl");
        Files.writeString(tclFile, tcl);
        // catch: after a Tcl error XLE would otherwise skip the exit and wait for input.
        return writeScript(workDir.resolve("xle-lexical-edges.sh"), scriptHeader()
                + "xle -noTk -e \"catch {source {" + scriptPath(tclFile) + "}} message; puts \\$message; exit\"\n");
    }

    /** {@code text} as one Tcl word. Non-ASCII characters are escaped, so they do not depend on
     *  the encoding Tcl reads the script in. */
    static String tclQuote(String text) {
        StringBuilder sb = new StringBuilder("\"");
        for (char c : text.toCharArray()) {
            if (c > 126 || c < 32) {
                sb.append(String.format("\\u%04x", (int) c));
            } else {
                if ("\\$\"[]".indexOf(c) >= 0) {
                    sb.append('\\');
                }
                sb.append(c);
            }
        }
        return sb.append('"').toString();
    }

    /**
     * If grammar is a single grammar, only translate grammar to LFG format
     * @throws IOException
     */
    public void useGlueGrammar() throws IOException {
        if (this.grammarPath.endsWith(".glue")) {
            GlueSemanticsParser gp = new GlueSemanticsParser(new VariableHandler());

            this.grammarPath = gp.convertGlueGrammar(this.grammarPath);
            // use this.grammarPath without .glue ending
            this.isGlue = true;
        } else {
            this.isGlue = false;
        }
    }


    /**
     * Points xle_paths.txt at a different grammar.
     *
     * Hardened 2026-08-21 after the file was observed being wiped by "update grammar" in
     * some configuration, which leaves every parse endpoint returning 500 because
     * {@link #initiateFromFile()} then reads an empty or blank grammar path. Three
     * separate holes, any of which could produce that:
     *
     * <ul>
     *   <li>No validation of the incoming path. A null or blank value wrote
     *       {@code grammar=""} or literally {@code grammar="null"} -- syntactically a
     *       fine file, semantically a dead XLE.</li>
     *   <li>{@code new FileWriter(f)} TRUNCATES immediately, before the replacement
     *       content is known good. Any failure -- or a second request interleaving -- left
     *       the live file empty or partial, with no copy of what it used to hold.</li>
     *   <li>The grammar line was located purely by position ({@code i == 1}) without
     *       checking it actually was the grammar line, so a file with any other layout was
     *       silently rewritten unchanged.</li>
     * </ul>
     *
     * Now: validate, build the replacement in full, verify it still parses as an
     * xle_paths file, and swap it in atomically. A failure leaves the existing file
     * untouched and says why.
     */
    public void updateGrammarPath(String grammarPath) {
        if (grammarPath == null || grammarPath.isBlank()) {
            throw new IllegalArgumentException(
                    "Refusing to update xle_paths.txt with an empty grammar path: that leaves XLE "
                            + "with no grammar and every parse failing.");
        }

        Path pathsFile = Paths.get(PathVariables.workingDirectory, "xle_paths.txt");
        List<String> lines;
        try {
            lines = Files.readAllLines(pathsFile);
        } catch (IOException e) {
            throw new RuntimeException("Cannot read " + pathsFile + " to update the grammar path", e);
        }

        if (lines.size() < 2 || !lines.get(1).trim().startsWith("grammar=")) {
            throw new IllegalStateException(
                    pathsFile + " does not have a grammar= line where it is expected (line 2); "
                            + "refusing to rewrite it. Found " + lines.size() + " line(s).");
        }

        List<String> updated = new ArrayList<>(lines);
        updated.set(1, "grammar=\"" + grammarPath + "\"");

        // Written beside the target and moved into place, so the live file is never in a
        // truncated state and a failure costs nothing.
        try {
            Path temp = Files.createTempFile(pathsFile.getParent(), "xle_paths", ".tmp");
            try {
                Files.write(temp, updated);
                try {
                    Files.move(temp, pathsFile, StandardCopyOption.REPLACE_EXISTING,
                            StandardCopyOption.ATOMIC_MOVE);
                } catch (AtomicMoveNotSupportedException atomicUnsupported) {
                    Files.move(temp, pathsFile, StandardCopyOption.REPLACE_EXISTING);
                }
            } catch (IOException e) {
                Files.deleteIfExists(temp);
                throw e;
            }
        } catch (IOException e) {
            throw new RuntimeException("Could not update the grammar path in " + pathsFile, e);
        }

        this.grammarPath = grammarPath;
        LOGGER.info("Updated grammar path in {} to {}", pathsFile, grammarPath);
    }
}



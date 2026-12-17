package de.ukon.liger.syntax.xle;

import de.ukon.liger.utilities.PathVariables;
import de.ukon.liger.utilities.XLEStarter;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.stream.Collectors;

/** Whether XLE runs on this machine, found out by starting it, without a grammar. */
public final class XLECheck {

    private static final String RUNS = "LIGER-XLE-CHECK";
    private static final int MESSAGE_LINES = 20;

    /** {@code output}: what XLE or the shell printed when it does not work; null when it does. */
    public record Result(boolean works, String output, long elapsedMs) {
    }

    private XLECheck() {
    }

    public static synchronized Result run() {
        long started = System.currentTimeMillis();
        Path workDir = null;
        String output;
        try {
            XLEStarter.locateXle();
            Path tmp = Paths.get(PathVariables.workingDirectory, "tmp").toAbsolutePath().normalize();
            Files.createDirectories(tmp);
            workDir = Files.createTempDirectory(tmp, "check-");
            output = XLELexicalEdges.run(XLEStarter.writeCheckScript(workDir, RUNS), workDir);
        } catch (IOException e) {
            output = e.getMessage();
        } finally {
            if (workDir != null) {
                XLEoperator.deleteWorkDir(workDir);
            }
        }
        return result(output, System.currentTimeMillis() - started);
    }

    static Result result(String output, long elapsedMs) {
        boolean works = output != null && output.lines().anyMatch(line -> line.strip().equals(RUNS));
        String message = output == null ? "" : output.lines().map(String::strip).filter(line -> !line.isEmpty())
                .limit(MESSAGE_LINES).collect(Collectors.joining("\n"));
        return new Result(works, works ? null : message.isEmpty() ? "XLE ended without a word" : message, elapsedMs);
    }
}

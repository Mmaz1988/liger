package de.ukon.liger.utilities;

/**
 * The XLE grammar this LiGER has loaded: one per process, used by every XLE parse. There is no
 * fallback grammar. {@code webservice.LigerStateService} restores it after a restart.
 */
public final class LoadedGrammar {

    /** A parse was asked for while no grammar is loaded; the message says why there is none. */
    public static class NoneLoaded extends IllegalStateException {
        NoneLoaded(String message) {
            super(message);
        }
    }

    public static final String NOT_YET = "No grammar has been loaded yet.";

    private static String path;
    private static String message = NOT_YET;

    private LoadedGrammar() {
    }

    /** As it was loaded: a {@code .glue} grammar's own path, not the {@code .lfg} made from it.
     *  Null when there is none. */
    public static synchronized String path() {
        return path;
    }

    /** Why there is no grammar, or a remark on the loaded one; may be null then. */
    public static synchronized String message() {
        return message;
    }

    static synchronized void set(String grammarPath) {
        path = grammarPath;
        message = null;
    }

    public static synchronized void remark(String text) {
        message = text;
    }

    /** {@link #path()}, or {@link NoneLoaded}. */
    static synchronized String require() {
        if (path == null) {
            throw new NoneLoaded("LiGER cannot parse with XLE: " + message);
        }
        return path;
    }

    /** For tests, and a command line without a grammar. */
    public static synchronized void clear() {
        path = null;
        message = NOT_YET;
    }
}

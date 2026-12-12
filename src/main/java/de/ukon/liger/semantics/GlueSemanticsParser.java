package de.ukon.liger.semantics;

import de.ukon.liger.utilities.VariableHandler;

import java.io.File;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

public class GlueSemanticsParser {

    private final static Logger LOGGER = LoggerFactory.getLogger(GlueSemanticsParser.class);


    public LinearLogicParser llp;
    public VariableHandler vh;

    public GlueSemanticsParser(VariableHandler vh) {
        this.vh = vh;
        this.llp = new LinearLogicParser(vh);

    }

    public static void main(String[] args) throws IOException {


        /*
         String testFile = "/Users/princess_zelda/Projects/multistage_proving/multistage_grammar.lfg.glue";

        GlueSemanticsParser gs = new GlueSemanticsParser(new VariableHandler());

        gs.createLFGfile(testFile);

         */

        GlueSemanticsParser glueSemanticsParser = new GlueSemanticsParser(new VariableHandler());

        /*
        String mc =  glueSemanticsParser.parseMeaningConstructor(":$ lam(U,lam(V,lam(E,merge(drs([],[]),merge(app(U,E),app(V,E)))))) :\n" +
                "\t    ((%scope_e -o s::^_t) -o ((%scope_v -o %scope_t) -o (%scope_v -o %scope_t))),");
                */

        String mc =  glueSemanticsParser.parseMeaningConstructor("        :$ test :\n" +
                "\t    \t((s::^ COORD1)_e -o ((s::^ COORD2)_e -o (s::^ COORD2)))");

        /*

         */

        System.out.println(mc);

    }

    /** One lock per grammar folder: a check of a grammar store copy (/xle_lexical_edges) and a
     *  load or parse of the same copy would otherwise write the same .lfg files at once. */
    private static final java.util.concurrent.ConcurrentHashMap<Path, Object> CONVERSION_LOCKS =
            new java.util.concurrent.ConcurrentHashMap<>();

    public String convertGlueGrammar(String grammarString) throws IOException {
        //get all files in glueDir

        //Determine glueDir from selected file (i.e., the dir the file is in)

        File grammarFile = new File(grammarString);
        String glueDir = grammarFile.getParent();

        List<Path> files = new ArrayList<>();
        Files.walk(Path.of(glueDir)).filter(Files::isRegularFile).forEach(files::add);

        Object lock = CONVERSION_LOCKS.computeIfAbsent(Path.of(glueDir).toAbsolutePath().normalize(), d -> new Object());
        synchronized (lock) {
            for (Path file : files) {
                if (file.toString().endsWith(".lfg.glue")) {
                    createLFGfile(file.toString());
                }
            }
        }
        return grammarString.substring(0,grammarString.length() - 5);
    }

    public void createLFGfile(String lfgGlueFile) throws IOException {
        //open File lfgGlueFile and read to String


        String content = Files.readString(Path.of(lfgGlueFile));


        Pattern p = Pattern.compile("(?s)(?m):\\$(.+?)(\\.\\r?\\n|;\\r?\\n|,\\r?\\n)");

        Pattern lb = Pattern.compile(",\\r?\\n");
        Pattern cat = Pattern.compile(";\\r?\\n");

        Matcher m = p.matcher(content);

        while (m.find()) { // using find instead of matches
            String mcLine = m.group(0);
            String mc = m.group(1);
            String parsed = parseMeaningConstructor(mc);
            String end = m.group(2);
            Matcher m2 = lb.matcher(end);
            Matcher m3 = cat.matcher(end);

            if (m3.matches()) {
                parsed = parsed + ";\n";
            }

            if (!m2.matches() && !m3.matches()) {
                parsed = parsed + ".\n";
            }


            content = content.replace(mcLine, parsed);
        }

        // Every request converts the grammar again, while another request's XLE may be reading the
        // .lfg: so write only when it changes, and never in place (a truncate-then-write could be
        // read half-written). The conversion is deterministic, so normally nothing is written.
        Path target = Path.of(lfgGlueFile.replace(".lfg.glue", ".lfg"));
        if (Files.exists(target) && Files.readString(target).equals(content)) {
            return;
        }
        Path temp = Files.createTempFile(target.toAbsolutePath().getParent(), target.getFileName().toString(), ".tmp");
        try {
            Files.writeString(temp, content);
            try {
                Files.move(temp, target, java.nio.file.StandardCopyOption.REPLACE_EXISTING,
                        java.nio.file.StandardCopyOption.ATOMIC_MOVE);
            } catch (java.nio.file.AtomicMoveNotSupportedException e) {
                Files.move(temp, target, java.nio.file.StandardCopyOption.REPLACE_EXISTING);
            }
        } finally {
            Files.deleteIfExists(temp);
        }

    }


    public String parseMeaningConstructor(String mc) {
        //split at :
        String[] parts = mc.split(" :\\s+");

        String[] llandparams = parts[1].split("\\|\\|");

        String params = null;

        if (llandparams.length == 2)
        {
            params = llandparams[1];
        }

        validateExclusiveFlags(params);

        try {

            String[] ll = llp.linearLogic2AVM(llandparams[0].trim());
            String prologLL = ll[1];

            //encode meaning
            String meaning = Quoter.backquoteSpaceRegion(parts[0]);
            String meaningVar = this.vh.returnNewVar(VariableHandler.variableType.LOCAL_NAME,null);
            String concat = "@(CONCAT" + meaning + " " + meaningVar + ")";


            List<String> paramStrings = new ArrayList<>();
            //encode parameters
            if (params != null)
            {
                String[] paramList = params.trim().split(",");
                for (String param : paramList) {
                    param = param.trim();
                    switch (param) {
                        case "noscope":
                            paramStrings.add("@(NOSCOPE " + ll[0] + ")");
                            break;
                        case "insitu":
                            paramStrings.add("@(INSITU " + ll[0] + ")");
                            break;
                        case ("widescope"):
                            //TODO
                            break;
                    }
                }

            }

            StringBuilder sb = new StringBuilder();
            sb.append(prologLL);
            sb.append(System.lineSeparator());
            sb.append(concat);
            sb.append(System.lineSeparator());
            sb.append("@(GLUE-MEANING " + ll[0] + " " + meaningVar +  ")");

            for (String paramString : paramStrings) {
                sb.append(System.lineSeparator());
                sb.append(paramString);
            }

            return sb.toString();

        } catch (Exception e) {
            LOGGER.error("Error parsing meaning constructor: {}", mc, e);
        }
        return null;
    }

    private void validateExclusiveFlags(String params) {
        if (params == null) {
            return;
        }

        boolean noscope = false;
        boolean insitu = false;

        for (String param : params.trim().split(",")) {
            String normalized = param.trim();
            if ("noscope".equals(normalized)) {
                noscope = true;
            } else if ("insitu".equals(normalized)) {
                insitu = true;
            }
        }

        if (noscope && insitu) {
            throw new IllegalArgumentException("noscope and insitu are mutually exclusive");
        }
    }


    static class Quoter {

        private static final List<Character> xleQuotedChars = Arrays.asList('<', '>', '(', ')', '{', '}', '[', ']', '*', '+',
                '-', '&', '|', '\\', '/', '~', '^', '$', '`', '#', '\'', ',', ':', '?', '=', '!', '@', '.', ';', '_');


        public static String backquoteSpaceRegion(String input) {
            StringBuilder output = new StringBuilder();
            for (char c : input.toCharArray()) {
                if (xleQuotedChars.contains(c)) {
                    output.append(' ');
                    output.append('`');
                    output.append(c);
                    output.append(' ');
                } else {
                    output.append(c);
                }
            }
            return output.toString();
        }
    }
}

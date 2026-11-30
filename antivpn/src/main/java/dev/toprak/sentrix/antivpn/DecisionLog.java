package dev.toprak.sentrix.antivpn;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.time.format.DateTimeFormatter;
import java.util.concurrent.Executor;
import java.util.logging.Logger;

/**
 * Writes one line per decision to the console and, if enabled, to {@code decisions.log} in the module folder (rotated
 * to {@code decisions.log.1} at 5 MB). Clean joins are only written with {@code log.clean-joins: true}. Addresses appear
 * here (server owner only), never in public chat.
 */
public final class DecisionLog {

    static final long ROTATE_BYTES = 5L * 1024 * 1024;

    private final Logger logger;
    private final File file;
    private final Executor writer;

    /**
     * @param logger console logger
     * @param file   {@code decisions.log}
     * @param writer runs file writes off the calling thread
     */
    public DecisionLog(Logger logger, File file, Executor writer) {
        this.logger = logger;
        this.file = file;
        this.writer = writer;
    }

    /**
     * @param d        the decision
     * @param settings current settings
     */
    public void record(LoginGuard.Decision d, Settings settings) {
        Verdict v = d.verdict();
        boolean interesting = v.detected();
        if (!interesting && !settings.logCleanJoins()) {
            return;
        }
        String what;
        if (v.privateAddress()) {
            what = "private address";
        } else if (v.detected()) {
            what = v.category().key() + " (" + v.source() + ")";
        } else {
            what = v.externalAnswered() ? "clean (lists + services)" : "clean";
        }
        String line = d.name() + " " + v.ip() + ": " + what + " -> " + d.outcome();
        logger.info(line);
        if (settings.logFile()) {
            String stamped = DateTimeFormatter.ISO_INSTANT.format(d.time()) + " " + d.id() + " " + line + "\n";
            writer.execute(() -> append(stamped));
        }
    }

    private void append(String line) {
        try {
            File parent = file.getAbsoluteFile().getParentFile();
            if (parent != null) {
                parent.mkdirs();
            }
            if (file.isFile() && file.length() > ROTATE_BYTES) {
                Files.move(file.toPath(), new File(file.getPath() + ".1").toPath(), StandardCopyOption.REPLACE_EXISTING);
            }
            Files.writeString(file.toPath(), line, StandardCharsets.UTF_8, StandardOpenOption.CREATE,
                    StandardOpenOption.APPEND);
        } catch (IOException e) {
            logger.warning("Could not write " + file.getName() + ": " + e.getMessage());
        }
    }
}

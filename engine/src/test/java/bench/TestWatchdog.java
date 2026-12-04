package bench;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;

import org.junit.jupiter.api.extension.AfterEachCallback;
import org.junit.jupiter.api.extension.BeforeEachCallback;
import org.junit.jupiter.api.extension.ExtensionContext;

/**
 * Dumps every thread when a test runs longer than expected (-Dbench.test.watchdogSeconds, default 240), then again
 * every minute while it keeps running. The dumps go to stderr and to target/thread-dumps. Registered for every test
 * through META-INF/services and junit-platform.properties, so a hang is diagnosable from the first time it happens.
 */
public class TestWatchdog implements BeforeEachCallback, AfterEachCallback {
    private static final ScheduledExecutorService TIMER = Executors.newSingleThreadScheduledExecutor(r -> {
        Thread t = new Thread(r, "test-watchdog");
        t.setDaemon(true);
        return t;
    });
    private static final ExtensionContext.Namespace NS = ExtensionContext.Namespace.create(TestWatchdog.class);

    @Override
    public void beforeEach(ExtensionContext ctx) {
        long seconds = Long.getLong("bench.test.watchdogSeconds", 240);
        String name = ctx.getRequiredTestClass().getSimpleName() + "." + ctx.getDisplayName();
        long start = System.nanoTime();
        ScheduledFuture<?> f = TIMER.scheduleAtFixedRate(() -> dump(name, start), seconds, 60, TimeUnit.SECONDS);
        ctx.getStore(NS).put("timer", f);
    }

    @Override
    public void afterEach(ExtensionContext ctx) {
        ScheduledFuture<?> f = ctx.getStore(NS).remove("timer", ScheduledFuture.class);
        if (f != null) {
            f.cancel(false);
        }
    }

    private static void dump(String test, long start) {
        String reason = test + " still running after " + (System.nanoTime() - start) / 1_000_000_000L + " s";
        String dump = ThreadDumps.all(reason);
        System.err.print(dump);
        try {
            Path dir = Path.of(System.getProperty("bench.root", ".."), "engine", "target", "thread-dumps");
            Files.createDirectories(dir);
            Files.writeString(dir.resolve(test.replaceAll("[^A-Za-z0-9._-]", "_") + "-" + System.currentTimeMillis() + ".txt"), dump);
        } catch (Exception e) {
            System.err.println("[watchdog] could not write the dump: " + e);
        }
    }
}

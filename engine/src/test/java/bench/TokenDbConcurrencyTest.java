package bench;

import static org.junit.jupiter.api.Assertions.assertEquals;

import forge.StaticData;
import forge.token.TokenDb;
import forge.util.MyRandom;
import java.util.ArrayList;
import java.util.List;
import java.util.Random;
import java.util.TreeSet;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

/**
 * Games played side by side must not change each other's random stream through Forge's shared token database
 * (patch 0045). TokenDb loads a token's printings the first time any game asks for it and picks one with
 * Aggregates.random, which draws once per printing. Unsynchronised, two games that first met a token at once could
 * leave a printing missing or listed twice, so a game's later draws depended on which game got there first: the card
 * probe's results changed from run to run with four threads and never with one.
 */
class TokenDbConcurrencyTest {

    @BeforeAll
    static void init() {
        ForgeRuntime.init();
    }

    /** For each lookup, in order, how many random draws this thread had made after it. */
    private static List<Long> lookups(TokenDb db, List<String> names) {
        MyRandom.setRandom(new Random(1));
        final List<Long> draws = new ArrayList<>(names.size());
        for (String n : names) {
            db.getToken(n);
            draws.add(MyRandom.callCount());
        }
        return draws;
    }

    @Test
    void concurrentFirstLookupsDrawLikeSequentialOnes() throws Exception {
        final TokenDb shared = StaticData.instance().getAllTokens();
        final List<String> names = new ArrayList<>(new TreeSet<>(shared.getRules().keySet())).subList(0, 300);
        final TokenDb alone = new TokenDb(shared.getRules(), StaticData.instance().getEditions());
        final List<Long> sequential = lookups(alone, names);
        final int printings = alone.getAllTokens().size();

        final int threads = 8;
        final ExecutorService pool = Executors.newFixedThreadPool(threads);
        try {
            for (int round = 0; round < 4; round++) {
                final TokenDb fresh = new TokenDb(shared.getRules(), StaticData.instance().getEditions());
                final CountDownLatch start = new CountDownLatch(1);
                final List<Future<List<Long>>> runs = new ArrayList<>();
                for (int t = 0; t < threads; t++) {
                    runs.add(pool.submit(() -> {
                        start.await();
                        return lookups(fresh, names);
                    }));
                }
                start.countDown();
                for (Future<List<Long>> r : runs) {
                    assertEquals(sequential, r.get(), "a thread's random draws depended on the other threads");
                }
                assertEquals(printings, fresh.getAllTokens().size(), "a printing was lost or listed twice");
            }
        } finally {
            pool.shutdownNow();
        }
    }

}

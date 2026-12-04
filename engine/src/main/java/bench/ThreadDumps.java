package bench;

import java.lang.management.LockInfo;
import java.lang.management.ManagementFactory;
import java.lang.management.MonitorInfo;
import java.lang.management.ThreadInfo;
import java.lang.management.ThreadMXBean;

/** Thread dumps with lock information, for diagnosing games or tests that stop making progress. */
public final class ThreadDumps {
    private ThreadDumps() { }

    /** Every live thread's stack, the locks it holds and the lock it waits for, and any deadlock the JVM finds. */
    public static String all(String reason) {
        ThreadMXBean mx = ManagementFactory.getThreadMXBean();
        StringBuilder b = new StringBuilder("=== thread dump: ").append(reason).append(" ===\n");
        long[] deadlocked = mx.findDeadlockedThreads();
        if (deadlocked != null) {
            b.append("DEADLOCK between threads:");
            for (long id : deadlocked) {
                b.append(' ').append(id);
            }
            b.append('\n');
        }
        for (ThreadInfo t : mx.dumpAllThreads(mx.isObjectMonitorUsageSupported(), mx.isSynchronizerUsageSupported())) {
            append(b, t);
        }
        return b.append("=== end of thread dump ===\n").toString();
    }

    /** One thread's stack with its lock information (empty if the thread has ended). */
    public static String of(Thread thread) {
        ThreadMXBean mx = ManagementFactory.getThreadMXBean();
        ThreadInfo[] infos = mx.getThreadInfo(new long[] {thread.getId()}, mx.isObjectMonitorUsageSupported(), mx.isSynchronizerUsageSupported());
        StringBuilder b = new StringBuilder();
        if (infos.length > 0 && infos[0] != null) {
            append(b, infos[0]);
        }
        return b.toString();
    }

    private static void append(StringBuilder b, ThreadInfo t) {
        b.append('"').append(t.getThreadName()).append("\" id=").append(t.getThreadId()).append(' ').append(t.getThreadState());
        if (t.getLockName() != null) {
            b.append(" waiting for ").append(t.getLockName());
            if (t.getLockOwnerName() != null) {
                b.append(" held by \"").append(t.getLockOwnerName()).append("\" id=").append(t.getLockOwnerId());
            }
        }
        b.append('\n');
        StackTraceElement[] st = t.getStackTrace();
        MonitorInfo[] monitors = t.getLockedMonitors();
        for (int i = 0; i < st.length; i++) {
            b.append("    at ").append(st[i]).append('\n');
            for (MonitorInfo m : monitors) {
                if (m.getLockedStackDepth() == i) {
                    b.append("      - locked ").append(m).append('\n');
                }
            }
        }
        LockInfo[] syncs = t.getLockedSynchronizers();
        if (syncs.length > 0) {
            b.append("    locked synchronizers:");
            for (LockInfo l : syncs) {
                b.append(' ').append(l);
            }
            b.append('\n');
        }
        b.append('\n');
    }
}

package com.qqqlink.sync;

import com.qqqlink.core.Stager;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;

/** Live, thread-safe progress of a staging run, read by the progress screen every frame. */
public final class StagingProgress implements Stager.Listener {
    public record Active(String path, long size, long done) {}

    private volatile Stager.Phase phase = Stager.Phase.DOWNLOADING;
    private volatile int filesTotal;
    private volatile long bytesTotal;
    private final AtomicInteger filesDone = new AtomicInteger();
    private final AtomicLong bytesDone = new AtomicLong();
    private final Map<String, long[]> active = new ConcurrentHashMap<>();
    private final List<String> messages = new ArrayList<>();
    private final long startedAt = System.currentTimeMillis();
    private volatile String currentFile = "";

    // speed sampling
    private long sampleAt = startedAt;
    private long sampleBytes;
    private volatile double bytesPerSecond;

    @Override public void phase(Stager.Phase phase) { this.phase = phase; }

    @Override public void totals(int files, long bytes) {
        this.filesTotal = files;
        this.bytesTotal = bytes;
    }

    @Override public void fileStarted(String path, long size) {
        active.put(path, new long[]{size, 0});
        currentFile = path;
    }

    @Override public void fileProgress(String path, long delta) {
        long[] a = active.get(path);
        if (a != null) a[1] = Math.max(0, a[1] + delta);
        bytesDone.addAndGet(delta);
    }

    @Override public void fileFinished(String path) {
        active.remove(path);
        filesDone.incrementAndGet();
    }

    public synchronized void message(String m) { messages.add(m); }

    public synchronized List<String> messages() { return List.copyOf(messages); }

    public Stager.Phase phase() { return phase; }

    public int filesTotal() { return filesTotal; }

    public int filesDone() { return filesDone.get(); }

    public long bytesTotal() { return bytesTotal; }

    public long bytesDone() { return Math.max(0, bytesDone.get()); }

    public String currentFile() { return currentFile; }

    public double fraction() {
        if (phase == Stager.Phase.CHECKING || phase == Stager.Phase.PLANNING) return 1.0;
        long total = bytesTotal;
        if (total <= 0) return filesTotal == 0 ? 1.0 : (double) filesDone() / filesTotal;
        return Math.min(1.0, (double) bytesDone() / total);
    }

    public List<Active> active() {
        List<Active> list = new ArrayList<>();
        active.forEach((p, a) -> list.add(new Active(p, a[0], a[1])));
        list.sort((x, y) -> Long.compare(y.size(), x.size()));
        return list;
    }

    /** Bytes per second over the last couple of seconds. */
    public synchronized double speed() {
        long now = System.currentTimeMillis();
        if (now - sampleAt >= 1000) {
            long b = bytesDone();
            double instant = (b - sampleBytes) * 1000.0 / (now - sampleAt);
            bytesPerSecond = bytesPerSecond == 0 ? instant : bytesPerSecond * 0.6 + instant * 0.4;
            sampleAt = now;
            sampleBytes = b;
        }
        return Math.max(0, bytesPerSecond);
    }

    public long elapsedMillis() { return System.currentTimeMillis() - startedAt; }
}

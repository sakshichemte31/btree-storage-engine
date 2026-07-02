package com.btree.bench;

import com.btree.buffer.BufferPool;
import com.btree.engine.BPlusTree;
import com.btree.engine.EngineConfig;
import com.btree.wal.WalManager;
import org.springframework.messaging.simp.SimpMessagingTemplate;
import org.springframework.stereotype.Component;

import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.concurrent.ThreadLocalRandom;
import java.util.logging.Logger;

/**
 * Benchmark runner.
 * Total ops and report interval read from EngineConfig — not hardcoded.
 */
@Component
public class BenchmarkRunner {

    private static final Logger log = Logger.getLogger(BenchmarkRunner.class.getName());
    private static final String WS_TOPIC = "/topic/benchmark";

    private final BPlusTree             tree;
    private final BufferPool            bufferPool;
    private final WalManager            walManager;
    private final SimpMessagingTemplate ws;
    private final EngineConfig          engineConfig;

    public BenchmarkRunner(BPlusTree tree, BufferPool bufferPool,
                            WalManager walManager, SimpMessagingTemplate ws,
                            EngineConfig engineConfig) {
        this.tree         = tree;
        this.bufferPool   = bufferPool;
        this.walManager   = walManager;
        this.ws           = ws;
        this.engineConfig = engineConfig;
    }

    public BenchmarkResult runFullBenchmark() throws Exception {
        int ops = engineConfig.getBenchmarkTotalOps();
        log.info("Full benchmark: " + ops + " sequential + " + ops + " random");
        bufferPool.resetStats();
        BenchmarkResult seq = runSequential(ops);
        BenchmarkResult rnd = runRandom(ops);
        return BenchmarkResult.combine(seq, rnd,
            bufferPool.getHitRate(), walManager.getWriteAmplificationBytes());
    }

    public BenchmarkResult runSequential(int count) throws Exception {
        log.info("Sequential benchmark: " + count);
        bufferPool.resetStats();
        long totalInsertNs = 0L, totalSearchNs = 0L;
        int  searchHits    = 0;
        int  interval      = engineConfig.getBenchmarkReportInterval();
        byte[] value       = ("seq-" + System.currentTimeMillis()).getBytes(StandardCharsets.UTF_8);

        for (int i = 0; i < count; i++) {
            long t0 = System.nanoTime();
            tree.insert(i, value);
            totalInsertNs += System.nanoTime() - t0;

            if (i % 10 == 0) {
                long ts0 = System.nanoTime();
                if (tree.search(i) != null) searchHits++;
                totalSearchNs += System.nanoTime() - ts0;
            }
            if ((i + 1) % interval == 0) {
                streamMetrics("sequential", i + 1, count, totalInsertNs, totalSearchNs, searchHits);
                try { Thread.sleep(150); } catch (InterruptedException e) { Thread.currentThread().interrupt(); break; }
            }
        }

        final double NS_PER_MS = 1_000_000.0; // nanoseconds → milliseconds conversion
        return new BenchmarkResult("sequential", count,
            totalInsertNs / (double) count / NS_PER_MS,
            searchHits > 0 ? totalSearchNs / (double) searchHits / NS_PER_MS : 0,
            bufferPool.getHitRate(), walManager.getWriteAmplificationBytes());
    }

    public BenchmarkResult runRandom(int count) throws Exception {
        log.info("Random benchmark: " + count);
        bufferPool.resetStats();
        long totalInsertNs = 0L, totalSearchNs = 0L;
        int  searchHits    = 0;
        int  interval      = engineConfig.getBenchmarkReportInterval();
        List<Long> keys    = new ArrayList<>();
        ThreadLocalRandom rng = ThreadLocalRandom.current();
        byte[] value = ("rnd-" + System.currentTimeMillis()).getBytes(StandardCharsets.UTF_8);

        for (int i = 0; i < count; i++) {
            long key = rng.nextLong(0, Long.MAX_VALUE / 2);
            long t0  = System.nanoTime();
            tree.insert(key, value);
            totalInsertNs += System.nanoTime() - t0;
            keys.add(key);

            if (i % 10 == 0 && !keys.isEmpty()) {
                long qk  = keys.get(rng.nextInt(keys.size()));
                long ts0 = System.nanoTime();
                if (tree.search(qk) != null) searchHits++;
                totalSearchNs += System.nanoTime() - ts0;
            }
            if ((i + 1) % interval == 0) {
                streamMetrics("random", i + 1, count, totalInsertNs, totalSearchNs, searchHits);
                try { Thread.sleep(150); } catch (InterruptedException e) { Thread.currentThread().interrupt(); break; }
            }
        }

        final double NS_PER_MS = 1_000_000.0; // nanoseconds → milliseconds conversion
        return new BenchmarkResult("random", count,
            totalInsertNs / (double) count / NS_PER_MS,
            searchHits > 0 ? totalSearchNs / (double) searchHits / NS_PER_MS : 0,
            bufferPool.getHitRate(), walManager.getWriteAmplificationBytes());
    }

    private void streamMetrics(String phase, int done, int total,
                                long totalInsertNs, long totalSearchNs, int searchHits) {
        try {
            final double NS_PER_MS = 1_000_000.0; // nanoseconds → milliseconds conversion
            Map<String, Object> msg = new LinkedHashMap<>();
            msg.put("phase",          phase);
            msg.put("opsCompleted",   done);
            msg.put("totalOps",       total);
            msg.put("progressPct",    (done * 100.0) / total);
            final double NS_PER_US = 1_000.0; // nanoseconds to microseconds
            msg.put("avgInsertMs",    totalInsertNs / (double) done / NS_PER_US);
            msg.put("avgSearchMs",    searchHits > 0 ? totalSearchNs / (double) searchHits / NS_PER_US : 0.0);
            msg.put("searchTargetMs", engineConfig.getSearchTargetMs());
            msg.put("hitRate",        bufferPool.getHitRate());
            msg.put("hitCount",       bufferPool.getHitCount());
            msg.put("missCount",      bufferPool.getMissCount());
            msg.put("walBytes",       walManager.getWriteAmplificationBytes());
            msg.put("poolSize",       bufferPool.getPoolSize());
            msg.put("poolCapacity",   engineConfig.getBufferPoolCapacity());
            msg.put("evictionCount",  bufferPool.getEvictionCount());
            msg.put("timestampMs",    System.currentTimeMillis());
            ws.convertAndSend(WS_TOPIC, msg);
        } catch (Exception e) {
            log.warning("WS stream error: " + e.getMessage());
        }
    }

    public record BenchmarkResult(
        String phase, int totalOps,
        double avgInsertMs, double avgSearchMs,
        double hitRate, long writeAmplificationBytes
    ) {
        public static BenchmarkResult combine(BenchmarkResult seq, BenchmarkResult rnd,
                                               double finalHitRate, long finalWalBytes) {
            return new BenchmarkResult("combined",
                seq.totalOps() + rnd.totalOps(),
                (seq.avgInsertMs() + rnd.avgInsertMs()) / 2.0,
                (seq.avgSearchMs() + rnd.avgSearchMs()) / 2.0,
                finalHitRate, finalWalBytes);
        }
    }
}

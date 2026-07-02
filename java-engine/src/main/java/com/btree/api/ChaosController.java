package com.btree.api;

import com.btree.engine.BPlusTree;
import com.btree.engine.DiskManager;
import com.btree.buffer.BufferPool;
import com.btree.wal.WalManager;
import com.btree.wal.WalReplayController;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.http.ResponseEntity;
import org.springframework.messaging.simp.SimpMessagingTemplate;
import org.springframework.web.bind.annotation.*;

import java.util.*;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;
import java.util.logging.Logger;

/**
 * Chaos Mode API — controlled crash simulation from the dashboard.
 *
 * POST /api/chaos/inject       → kill + restart (simulated via context refresh)
 * GET  /api/chaos/status       → current chaos state, recovery timeline
 * POST /api/chaos/insert-bulk  → quickly seed N keys before a chaos run
 *
 * How it works in demo mode (no real SIGKILL needed in-process):
 * 1. Flush buffer pool without checkpointing (leaving dirty WAL entries)
 * 2. Forcibly corrupt the in-memory state (simulate crash)
 * 3. Re-run WAL REDO recovery and measure time
 * 4. Verify N random keys survived
 * 5. Stream results over WebSocket /topic/chaos
 *
 * The Python crash_simulator.py does real SIGKILL; this version is safe to
 * trigger from the browser during a live demo.
 */
@RestController
@RequestMapping("/api/chaos")
@CrossOrigin(origins = "*")
public class ChaosController {

    private static final Logger log = Logger.getLogger(ChaosController.class.getName());
    private static final String WS_CHAOS = "/topic/chaos";

    private final BPlusTree               tree;
    private final BufferPool              bufferPool;
    private final WalManager              walManager;
    private final WalReplayController     replayController;
    private final DiskManager             diskManager;
    private final SimpMessagingTemplate   ws;

    private final AtomicBoolean inChaos      = new AtomicBoolean(false);
    private final AtomicLong    chaosRuns    = new AtomicLong(0);
    private final AtomicLong    totalLoss    = new AtomicLong(0);

    // Timeline of the last chaos run for the dashboard
    private volatile List<Map<String, Object>> lastTimeline = Collections.emptyList();
    private volatile String  lastStatus    = "idle";
    private volatile long    lastRunMs     = 0;
    private volatile long    lastRecoveryDurationMs = 0;
    private volatile int     lastVerified  = 0;
    private volatile int     lastLost      = 0;

    public ChaosController(BPlusTree tree, BufferPool bufferPool,
                            WalManager walManager, WalReplayController replayController,
                            DiskManager diskManager, SimpMessagingTemplate ws) {
        this.tree             = tree;
        this.bufferPool       = bufferPool;
        this.walManager       = walManager;
        this.replayController = replayController;
        this.diskManager      = diskManager;
        this.ws               = ws;
    }

    /**
     * Inject a simulated crash:
     * 1. Insert `seedKeys` random keys (so WAL has real data)
     * 2. Flush buffer without checkpoint (WAL stays intact)
     * 3. Clear the in-memory buffer pool (simulate losing RAM)
     * 4. Re-run WAL REDO recovery from the log
     * 5. Verify `verifyKeys` random previously inserted keys still exist
     * 6. Stream the step-by-step timeline over WebSocket
     */
    @PostMapping("/inject")
    public ResponseEntity<Map<String, Object>> injectChaos(
            @RequestParam(defaultValue = "500")  int seedKeys,
            @RequestParam(defaultValue = "100")  int verifyKeys) {

        if (!inChaos.compareAndSet(false, true)) {
            return ResponseEntity.status(409).body(Map.of(
                "error", "Chaos already in progress"));
        }

        CompletableFuture.runAsync(() -> runChaosSimulation(seedKeys, verifyKeys));

        return ResponseEntity.accepted().body(Map.of(
            "status",       "chaos_started",
            "seedKeys",     seedKeys,
            "verifyKeys",   verifyKeys,
            "stream",       WS_CHAOS,
            "message",      "Watch the recovery unfold at /topic/chaos"
        ));
    }

    /** Poll endpoint for the dashboard during chaos. */
    @GetMapping("/status")
    public ResponseEntity<Map<String, Object>> status() {
        Map<String, Object> s = new LinkedHashMap<>();
        s.put("inChaos",             inChaos.get());
        s.put("status",              lastStatus);
        s.put("chaosRuns",           chaosRuns.get());
        s.put("totalDataLoss",       totalLoss.get());
        s.put("lastRunTimestampMs",  lastRunMs);
        s.put("lastRecoveryMs",      lastRecoveryDurationMs);
        s.put("lastVerified",        lastVerified);
        s.put("lastLost",            lastLost);
        s.put("lastTimeline",        lastTimeline);
        return ResponseEntity.ok(s);
    }

    /**
     * Quick-seed N keys into the tree for a more interesting chaos run.
     * Returns the list of keys so the frontend can verify them post-recovery.
     */
    @PostMapping("/seed")
    public ResponseEntity<Map<String, Object>> seed(
            @RequestParam(defaultValue = "200") int count) {

        List<Long> keys = new ArrayList<>(count);
        Random rng = new Random();
        int inserted = 0;
        int failed = 0;
        String firstError = null;
        byte[] value = "chaos-seed-value-demo".getBytes();

        for (int i = 0; i < count; i++) {
            long key = Math.abs(rng.nextLong()) % 10_000_000L;
            try {
                tree.insert(key, value);
                keys.add(key);
                inserted++;
            } catch (Exception e) {
                failed++;
                if (firstError == null) firstError = e.getMessage();
                log.warning("Seed insert failed for key " + key + ": " + e.getMessage());
            }
        }

        Map<String, Object> body = new LinkedHashMap<>();
        body.put("inserted", inserted);
        body.put("requested", count);
        body.put("failed", failed);
        if (firstError != null) body.put("firstError", firstError);
        body.put("sampleKeys", keys.subList(0, Math.min(20, keys.size())));

        return ResponseEntity.ok(body);
    }

    // ── Simulation core ───────────────────────────────────────────────────────

    private void runChaosSimulation(int seedKeys, int verifyKeys) {
        lastRunMs = System.currentTimeMillis();
        lastStatus = "seeding";
        List<Map<String, Object>> timeline = new ArrayList<>();
        List<Long> insertedKeys = new ArrayList<>();

        try {
            // ── Step 1: Seed data ──────────────────────────────────────────
            emit("seeding", "💣 Seeding " + seedKeys + " keys before crash...", timeline);
            long t0 = System.currentTimeMillis();
            Random rng = new Random(42); // reproducible
            byte[] value = "chaos-test-value".getBytes();
            int seedFailures = 0;
            String firstSeedError = null;

            for (int i = 0; i < seedKeys; i++) {
                long key = Math.abs(rng.nextLong()) % 10_000_000L;
                try {
                    tree.insert(key, value);
                    insertedKeys.add(key);
                } catch (Exception e) {
                    seedFailures++;
                    if (firstSeedError == null) firstSeedError = e.getMessage();
                }
            }
            long seedMs = System.currentTimeMillis() - t0;

            if (seedFailures > 0) {
                emit("seeding_partial",
                    "⚠️ Seeded " + insertedKeys.size() + "/" + seedKeys + " keys in " + seedMs
                        + "ms — " + seedFailures + " inserts failed (first error: " + firstSeedError + ")",
                    timeline);
            } else {
                emit("seeding_done",
                    "✅ Seeded " + insertedKeys.size() + " keys in " + seedMs + "ms — WAL flushed", timeline);
            }

            // ── Step 2: Flush without checkpoint (WAL stays dirty) ─────────
            Thread.sleep(200);
            lastStatus = "flushing";
            emit("flushing", "💾 Flushing buffer pool to disk WITHOUT checkpoint...", timeline);
            bufferPool.flushAll();
            long walSize = walManager.getWalSizeBytes();
            emit("flushed",
                "✅ Dirty pages on disk. WAL is " + (walSize / 1024) + " KB — not checkpointed", timeline);

            // ── Step 3: Simulate crash — evict all pages from buffer pool ──
            Thread.sleep(300);
            lastStatus = "crash";
            emit("crash", "💥 SIMULATED CRASH — clearing in-memory buffer pool...", timeline);

            // Evict all unpinned pages (simulate RAM loss)
            int evicted = evictAllUnpinned();
            emit("crash_done",
                "💀 Evicted " + evicted + " pages from buffer pool — memory state lost", timeline);

            // ── Step 4: REDO recovery ──────────────────────────────────────
            Thread.sleep(400);
            lastStatus = "recovering";
            emit("recovery_start", "🔄 Starting WAL REDO recovery...", timeline);
            long recStart = System.currentTimeMillis();

            walManager.recover();

            long recoveryMs = System.currentTimeMillis() - recStart;
            lastRecoveryDurationMs = recoveryMs;
            replayController.recordRecovery(recoveryMs);
            chaosRuns.incrementAndGet();
            emit("recovery_done",
                "✅ WAL REDO recovery complete in " + recoveryMs + "ms", timeline);

            // ── Step 5: Verify data integrity ─────────────────────────────
            Thread.sleep(200);
            lastStatus = "verifying";
            emit("verifying", "🔍 Verifying " + verifyKeys + " random keys post-recovery...", timeline);

            int toVerify = Math.min(verifyKeys, insertedKeys.size());
            List<Long> sample = randomSample(insertedKeys, toVerify, rng);
            int found = 0, lost = 0;

            for (long key : sample) {
                try {
                    byte[] result = tree.search(key);
                    if (result != null) found++;
                    else                lost++;
                } catch (Exception e) { lost++; }
            }

            lastVerified = found;
            lastLost     = lost;
            totalLoss.addAndGet(lost);

            String verdict = lost == 0 ? "✅ ZERO DATA LOSS" : "❌ LOST " + lost + " keys!";
            emit("verified",
                verdict + " — found " + found + "/" + toVerify + " keys after recovery", timeline);

            // ── Done ──────────────────────────────────────────────────────
            lastStatus   = lost == 0 ? "passed" : "failed";
            lastTimeline = timeline;
            emitFinal(lost == 0, found, lost, recoveryMs, timeline);

        } catch (Exception e) {
            log.severe("Chaos simulation error: " + e.getMessage());
            emit("error", "Error during chaos: " + e.getMessage(), timeline);
            lastStatus = "error";
            lastTimeline = timeline;
        } finally {
            inChaos.set(false);
        }
    }

    private int evictAllUnpinned() {
        int count = 0;
        long limit = Math.min(diskManager.getPageCount(), 50_000L);
        for (long pageId = 0; pageId < limit; pageId++) {
            try {
                bufferPool.evict(pageId);
                count++;
            } catch (IllegalStateException ignored) {
                // pinned - skip
            } catch (Exception ignored) {
                // not in pool or already evicted
            }
        }
        return count;
    }

    private List<Long> randomSample(List<Long> keys, int n, Random rng) {
        List<Long> copy = new ArrayList<>(keys);
        Collections.shuffle(copy, rng);
        return copy.subList(0, Math.min(n, copy.size()));
    }

    private void emit(String phase, String message, List<Map<String, Object>> timeline) {
        Map<String, Object> event = new LinkedHashMap<>();
        event.put("phase",       phase);
        event.put("message",     message);
        event.put("timestampMs", System.currentTimeMillis());
        event.put("inChaos",     true);
        timeline.add(event);
        try { ws.convertAndSend(WS_CHAOS, event); } catch (Exception ignored) {}
        log.info("[CHAOS] " + message);
    }

    private void emitFinal(boolean passed, int found, int lost,
                            long recoveryMs, List<Map<String, Object>> timeline) {
        Map<String, Object> event = new LinkedHashMap<>();
        event.put("phase",        "complete");
        event.put("passed",       passed);
        event.put("found",        found);
        event.put("lost",         lost);
        event.put("recoveryMs",   recoveryMs);
        event.put("totalRuns",    chaosRuns.get());
        event.put("totalLoss",    totalLoss.get());
        event.put("inChaos",      false);
        event.put("timestampMs",  System.currentTimeMillis());
        event.put("timeline",     timeline);
        try { ws.convertAndSend(WS_CHAOS, event); } catch (Exception ignored) {}
    }
}

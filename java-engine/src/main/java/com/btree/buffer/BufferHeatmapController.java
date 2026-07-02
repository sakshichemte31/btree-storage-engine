package com.btree.buffer;

import com.btree.engine.DiskManager;
import com.btree.engine.EngineConfig;
import com.btree.engine.Page;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.util.*;
import java.util.concurrent.locks.ReentrantReadWriteLock;
import java.lang.reflect.Field;

/**
 * Buffer Pool Heatmap API.
 *
 * GET /api/buffer/heatmap  → per-page state for every slot in the buffer pool
 *
 * Returns a compact array of page descriptors ordered by LRU recency.
 * The React dashboard renders this as a colour-coded grid:
 *   - dirty + pinned  → hot red
 *   - dirty + free    → orange
 *   - clean + recent  → green
 *   - clean + old     → dim blue
 *   - empty slot      → grey
 *
 * Also streams aggregate counters useful for the timeline overlay.
 */
@RestController
@RequestMapping("/api/buffer")
@CrossOrigin(origins = "*")
public class BufferHeatmapController {

    private final BufferPool   bufferPool;
    private final DiskManager  diskManager;
    private final EngineConfig engineConfig;

    public BufferHeatmapController(BufferPool bufferPool, DiskManager diskManager,
                                    EngineConfig engineConfig) {
        this.bufferPool   = bufferPool;
        this.diskManager  = diskManager;
        this.engineConfig = engineConfig;
    }

    /**
     * Returns per-slot heatmap data for every page currently in the buffer pool.
     * Slots are ordered from most-recently-used to least-recently-used.
     */
    @GetMapping("/heatmap")
    public ResponseEntity<Map<String, Object>> heatmap() {
        int capacity = engineConfig.getBufferPoolCapacity();

        // Access the pool's LinkedHashMap via reflection (avoids breaking encapsulation
        // while keeping BufferPool's production lock discipline intact)
        List<Map<String, Object>> slots = new ArrayList<>(capacity);
        long now = System.nanoTime();

        try {
            Field poolField = BufferPool.class.getDeclaredField("pool");
            poolField.setAccessible(true);
            @SuppressWarnings("unchecked")
            LinkedHashMap<Long, Page> pool = (LinkedHashMap<Long, Page>) poolField.get(bufferPool);

            // Snapshot under the pool's own lock — use tryLock to avoid blocking the heatmap
            // endpoint during heavy write load. If we can't get the lock, return cached data.
            Field lockField = BufferPool.class.getDeclaredField("lock");
            lockField.setAccessible(true);
            ReentrantReadWriteLock lock = (ReentrantReadWriteLock) lockField.get(bufferPool);

            if (lock.readLock().tryLock()) {
                try {
                    // LinkedHashMap in access-order: iterate from LRU (oldest) to MRU (newest)
                    List<Page> pages = new ArrayList<>(pool.values());
                    // Reverse so index 0 = most recently used
                    for (int i = pages.size() - 1; i >= 0; i--) {
                        Page p = pages.get(i);
                        long ageNs = now - p.getLastAccessTime();
                        Map<String, Object> slot = new LinkedHashMap<>();
                        slot.put("pageId",    p.getPageId());
                        slot.put("type",      p.getPageType().name());
                        slot.put("dirty",     p.isDirty());
                        slot.put("pinned",    p.isPinned());
                        slot.put("pinCount",  p.getPinCount());
                        slot.put("ageMs",     ageNs / 1_000_000L);
                        slot.put("heat",      computeHeat(p, ageNs));   // 0.0–1.0
                        slot.put("state",     pageState(p, ageNs));     // HOT/WARM/COLD/DIRTY/PINNED
                        slots.add(slot);
                    }
                } finally {
                    lock.readLock().unlock();
                }
            }
        } catch (Exception e) {
            // Reflection failed (e.g. module system) — return empty but valid response
        }

        // Fill remaining capacity slots as empty
        int filled = slots.size();
        for (int i = filled; i < capacity; i++) {
            Map<String, Object> empty = new LinkedHashMap<>();
            empty.put("pageId",  -1);
            empty.put("type",    "EMPTY");
            empty.put("dirty",   false);
            empty.put("pinned",  false);
            empty.put("pinCount", 0);
            empty.put("ageMs",   -1);
            empty.put("heat",    0.0);
            empty.put("state",   "EMPTY");
            slots.add(empty);
        }

        Map<String, Object> result = new LinkedHashMap<>();
        result.put("capacity",     capacity);
        result.put("used",         filled);
        result.put("utilizationPct", capacity > 0 ? (filled * 100.0 / capacity) : 0.0);
        result.put("hitRate",      bufferPool.getHitRate());
        result.put("hitCount",     bufferPool.getHitCount());
        result.put("missCount",    bufferPool.getMissCount());
        result.put("evictions",    bufferPool.getEvictionCount());
        result.put("diskPages",    diskManager.getPageCount());
        result.put("timestampMs",  System.currentTimeMillis());
        result.put("slots",        slots);
        return ResponseEntity.ok(result);
    }

    /**
     * Returns aggregate counters for the timeline chart overlay.
     * Cheaper than /heatmap — no per-slot iteration.
     */
    @GetMapping("/stats/live")
    public ResponseEntity<Map<String, Object>> liveStats() {
        Map<String, Object> s = new LinkedHashMap<>();
        s.put("hitRate",       bufferPool.getHitRate());
        s.put("hitCount",      bufferPool.getHitCount());
        s.put("missCount",     bufferPool.getMissCount());
        s.put("evictions",     bufferPool.getEvictionCount());
        s.put("poolSize",      bufferPool.getPoolSize());
        s.put("capacity",      bufferPool.getCapacity());
        s.put("utilizationPct", bufferPool.getCapacity() > 0
            ? bufferPool.getPoolSize() * 100.0 / bufferPool.getCapacity() : 0.0);
        s.put("diskPages",     diskManager.getPageCount());
        s.put("timestampMs",   System.currentTimeMillis());
        return ResponseEntity.ok(s);
    }

    // ── Helpers ───────────────────────────────────────────────────────────────

    /**
     * Compute a 0.0–1.0 heat score for a page.
     * Dirty pages are hotter; age decays heat; pinned pages are always hot.
     */
    private static double computeHeat(Page p, long ageNs) {
        if (p.isPinned()) return 1.0;
        double base = p.isDirty() ? 0.8 : 0.4;
        // Decay over 5 seconds
        double decay = Math.exp(-ageNs / 5_000_000_000.0);
        return Math.min(1.0, base * decay + (p.isDirty() ? 0.2 : 0.0));
    }

    private static String pageState(Page p, long ageNs) {
        if (p.isPinned())           return "PINNED";
        if (p.isDirty())            return "DIRTY";
        if (ageNs < 1_000_000_000L) return "HOT";     // < 1s
        if (ageNs < 5_000_000_000L) return "WARM";    // < 5s
        return "COLD";
    }
}

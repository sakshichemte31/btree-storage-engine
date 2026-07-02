package com.btree.freelist;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import jakarta.annotation.PostConstruct;
import jakarta.annotation.PreDestroy;
import java.io.*;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.nio.file.StandardOpenOption;
import java.util.*;
import java.util.concurrent.ConcurrentLinkedDeque;
import java.util.concurrent.atomic.AtomicLong;
import java.util.logging.Logger;

/**
 * Tracks freed (deleted-node) page IDs so they can be reused by future allocations.
 * Prevents unbounded file growth when many nodes are merged/deleted.
 *
 * Persistence: serialized to a small binary sidecar file (freelist.bin).
 * Format: [count: int][pageId: long, ...count times]
 *
 * Integration: DiskManager calls allocatePage() which checks this list first
 * before extending the file.
 */
@Component
public class FreePageList {

    private static final Logger log = Logger.getLogger(FreePageList.class.getName());

    @Value("${btree.storage.path:./data}")
    private String storagePath;

    @Value("${btree.freelist.max-size:100000}")
    private int maxSize;

    // In-memory free list — thread-safe LIFO (recently freed pages are hot in OS cache)
    private final Deque<Long> freePages = new ConcurrentLinkedDeque<>();

    // Stats
    private final AtomicLong totalFreed    = new AtomicLong(0);
    private final AtomicLong totalRecycled = new AtomicLong(0);

    @PostConstruct
    public void load() {
        Path freeFile = Paths.get(storagePath, "freelist.bin");
        if (!Files.exists(freeFile)) { log.info("FreePageList: no existing freelist.bin"); return; }
        try (FileChannel ch = FileChannel.open(freeFile, StandardOpenOption.READ)) {
            ByteBuffer header = ByteBuffer.allocate(4);
            ch.read(header); header.flip();
            int count = header.getInt();
            ByteBuffer body = ByteBuffer.allocate(count * Long.BYTES);
            ch.read(body); body.flip();
            for (int i = 0; i < count; i++) freePages.addFirst(body.getLong());
            log.info("FreePageList loaded " + count + " free pages from disk");
        } catch (IOException e) {
            log.warning("Could not load freelist.bin: " + e.getMessage());
        }
    }

    @PreDestroy
    public void persist() {
        Path freeFile = Paths.get(storagePath, "freelist.bin");
        try {
            Files.createDirectories(freeFile.getParent());
            List<Long> pages = new ArrayList<>(freePages);
            ByteBuffer buf   = ByteBuffer.allocate(4 + pages.size() * Long.BYTES);
            buf.putInt(pages.size());
            for (long p : pages) buf.putLong(p);
            buf.flip();
            try (FileChannel ch = FileChannel.open(freeFile,
                    StandardOpenOption.WRITE, StandardOpenOption.CREATE,
                    StandardOpenOption.TRUNCATE_EXISTING)) {
                while (buf.hasRemaining()) ch.write(buf);
                ch.force(true);
            }
            log.info("FreePageList persisted " + pages.size() + " free pages to disk");
        } catch (IOException e) {
            log.warning("Could not persist freelist.bin: " + e.getMessage());
        }
    }

    // ── API ───────────────────────────────────────────────────────────────────

    /**
     * Return a recycled page ID, or empty if none available.
     * Caller should fall back to allocating a new page from DiskManager.
     */
    public Optional<Long> poll() {
        Long pageId = freePages.pollFirst();
        if (pageId != null) totalRecycled.incrementAndGet();
        return Optional.ofNullable(pageId);
    }

    /**
     * Return a freed page ID to the pool for future reuse.
     * Silently drops if pool is full (bounded to prevent memory bloat).
     */
    public void free(long pageId) {
        if (freePages.size() < maxSize) {
            freePages.addFirst(pageId);
            totalFreed.incrementAndGet();
        }
    }

    public int  size()                { return freePages.size(); }
    public long getTotalFreed()       { return totalFreed.get(); }
    public long getTotalRecycled()    { return totalRecycled.get(); }
    public double getReuseRate() {
        long f = totalFreed.get();
        return f == 0 ? 0.0 : totalRecycled.get() * 100.0 / f;
    }

    public Map<String, Object> getStats() {
        Map<String, Object> s = new LinkedHashMap<>();
        s.put("freePages",     size());
        s.put("maxSize",       maxSize);
        s.put("totalFreed",    totalFreed.get());
        s.put("totalRecycled", totalRecycled.get());
        s.put("reuseRatePct",  String.format("%.1f", getReuseRate()));
        return s;
    }
}

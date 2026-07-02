package com.btree.buffer;

import com.btree.engine.DiskManager;
import com.btree.engine.EngineConfig;
import com.btree.engine.Page;
import org.springframework.stereotype.Component;

import jakarta.annotation.PostConstruct;
import java.io.IOException;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.locks.ReentrantReadWriteLock;
import java.util.logging.Logger;

/**
 * LRU Buffer Pool.
 * Capacity read live from EngineConfig — not hardcoded.
 */
@Component
public class BufferPool {

    private static final Logger log = Logger.getLogger(BufferPool.class.getName());

    private final DiskManager  diskManager;
    private final EngineConfig engineConfig;
    private final ReentrantReadWriteLock lock = new ReentrantReadWriteLock();

    private LinkedHashMap<Long, Page> pool;

    private final AtomicLong hitCount      = new AtomicLong(0);
    private final AtomicLong missCount     = new AtomicLong(0);
    private final AtomicLong evictionCount = new AtomicLong(0);

    public BufferPool(DiskManager diskManager, EngineConfig engineConfig) {
        this.diskManager  = diskManager;
        this.engineConfig = engineConfig;
    }

    @PostConstruct
    public void init() {
        int cap = engineConfig.getBufferPoolCapacity();
        pool = new LinkedHashMap<>(cap, 0.75f, true) {
            @Override
            protected boolean removeEldestEntry(Map.Entry<Long, Page> eldest) { return false; }
        };
        log.info("BufferPool initialized, capacity=" + cap);
    }

    public Page getPage(long pageId) throws IOException {
        lock.writeLock().lock();
        try {
            Page page = pool.get(pageId);
            if (page != null) { hitCount.incrementAndGet(); page.pin(); return page; }
            missCount.incrementAndGet();
            ensureCapacity();
            page = diskManager.readPageUnchecked(pageId);
            pool.put(pageId, page);
            page.pin();
            return page;
        } finally { lock.writeLock().unlock(); }
    }

    public Page newPage(long pageId, Page.PageType type) throws IOException {
        lock.writeLock().lock();
        try {
            ensureCapacity();
            Page page = new Page(pageId, type);
            page.setDirty(true);
            page.pin();
            pool.put(pageId, page);
            return page;
        } finally { lock.writeLock().unlock(); }
    }

    public void pin(long pageId) throws IOException {
        lock.writeLock().lock();
        try {
            Page page = pool.get(pageId);
            if (page == null) { getPage(pageId); return; }
            page.pin();
        } finally { lock.writeLock().unlock(); }
    }

    public void unpin(long pageId, boolean isDirty) {
        lock.writeLock().lock();
        try {
            Page page = pool.get(pageId);
            if (page == null) { log.warning("unpin: page " + pageId + " not in pool"); return; }
            page.unpin();
            if (isDirty) page.setDirty(true);
        } finally { lock.writeLock().unlock(); }
    }

    public void flushPage(long pageId) throws IOException {
        lock.writeLock().lock();
        try {
            Page page = pool.get(pageId);
            if (page != null && page.isDirty()) { diskManager.writePage(page); page.setDirty(false); }
        } finally { lock.writeLock().unlock(); }
    }

    public void flushAll() throws IOException {
        lock.writeLock().lock();
        try {
            for (Page page : pool.values())
                if (page.isDirty()) { diskManager.writePage(page); page.setDirty(false); }
            diskManager.fsync();
        } finally { lock.writeLock().unlock(); }
    }

    private void ensureCapacity() throws IOException {
        int cap = engineConfig.getBufferPoolCapacity();
        if (pool.size() < cap) return;
        Page victim = null;
        for (Page c : pool.values()) if (!c.isPinned()) { victim = c; break; }
        if (victim == null)
            throw new IOException("Buffer pool full (" + cap + ") — all pages pinned");
        if (victim.isDirty()) diskManager.writePage(victim);
        pool.remove(victim.getPageId());
        evictionCount.incrementAndGet();
    }

    public void evict(long pageId) throws IOException {
        lock.writeLock().lock();
        try {
            Page page = pool.get(pageId);
            if (page == null) return;
            if (page.isPinned()) throw new IllegalStateException("Cannot evict pinned page " + pageId);
            if (page.isDirty())  diskManager.writePage(page);
            pool.remove(pageId);
            evictionCount.incrementAndGet();
        } finally { lock.writeLock().unlock(); }
    }

    public long   getHitCount()       { return hitCount.get(); }
    public long   getMissCount()      { return missCount.get(); }
    public long   getEvictionCount()  { return evictionCount.get(); }
    public int    getPoolSize()       { return pool.size(); }
    public int    getCapacity()       { return engineConfig.getBufferPoolCapacity(); }
    public double getHitRate() {
        long total = hitCount.get() + missCount.get();
        return total == 0 ? 1.0 : (double) hitCount.get() / total;
    }
    public void resetStats() { hitCount.set(0); missCount.set(0); evictionCount.set(0); }
}

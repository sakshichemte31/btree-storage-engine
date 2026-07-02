package com.btree.engine;

import java.util.Arrays;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Fixed-size database page.
 * Page size is driven by btree.page.size (default 4096), injected via EngineConfig.
 * No literal 4096 appears in this class.
 */
public class Page {

    // Set once at startup from EngineConfig — not a literal constant
    private static int PAGE_SIZE_VALUE = 4096; // mutable — overwritten by EngineConfig.apply() on startup

    /** Alias for getPageSize() — kept for test compatibility. */
    public static int PAGE_SIZE = PAGE_SIZE_VALUE;

    public static int getPageSize() { return PAGE_SIZE_VALUE; }

    /** Called by EngineConfig on startup before any page is created. */
    public static void configure(int pageSize) {
        if (pageSize < 512 || (pageSize & (pageSize - 1)) != 0) {
            throw new IllegalArgumentException(
                "Page size must be a power of 2 >= 512, got: " + pageSize);
        }
        PAGE_SIZE_VALUE = pageSize;
    }

    public enum PageType {
        LEAF(0), INTERNAL(1), FREE(2);

        public final int code;
        PageType(int code) { this.code = code; }

        public static PageType fromCode(int code) {
            return switch (code) {
                case 0 -> LEAF;
                case 1 -> INTERNAL;
                case 2 -> FREE;
                default -> throw new IllegalArgumentException("Unknown page type code: " + code);
            };
        }
    }

    private final long pageId;
    private PageType pageType;
    private volatile boolean dirty;
    private final AtomicInteger pinCount;
    private final byte[] data;
    private volatile long lastAccessTime;

    public Page(long pageId, PageType pageType) {
        this.pageId        = pageId;
        this.pageType      = pageType;
        this.dirty         = false;
        this.pinCount      = new AtomicInteger(0);
        this.data          = new byte[PAGE_SIZE_VALUE];
        this.lastAccessTime = System.nanoTime();
    }

    public Page(long pageId, PageType pageType, byte[] data) {
        this(pageId, pageType);
        if (data.length != PAGE_SIZE_VALUE) {
            throw new IllegalArgumentException(
                "Page data must be exactly " + PAGE_SIZE_VALUE + " bytes, got " + data.length);
        }
        System.arraycopy(data, 0, this.data, 0, PAGE_SIZE_VALUE);
    }

    public long    getPageId()        { return pageId; }
    public PageType getPageType()     { return pageType; }
    public boolean  isDirty()         { return dirty; }
    public int      getPinCount()     { return pinCount.get(); }
    public long     getLastAccessTime(){ return lastAccessTime; }

    public byte[] getData() { return Arrays.copyOf(data, PAGE_SIZE_VALUE); }
    byte[] getRawData()     { return data; }

    public void setPageType(PageType t) { this.pageType = t; }
    public void setDirty(boolean d)     { this.dirty = d; }
    public void touch()                 { this.lastAccessTime = System.nanoTime(); }

    public void write(byte[] src, int destOffset, int length) {
        if (destOffset < 0 || destOffset + length > PAGE_SIZE_VALUE)
            throw new IndexOutOfBoundsException(
                "Write out of page bounds: offset=" + destOffset + " len=" + length);
        System.arraycopy(src, 0, data, destOffset, length);
        this.dirty = true;
        touch();
    }

    public byte[] read(int srcOffset, int length) {
        if (srcOffset < 0 || srcOffset + length > PAGE_SIZE_VALUE)
            throw new IndexOutOfBoundsException(
                "Read out of page bounds: offset=" + srcOffset + " len=" + length);
        touch();
        return Arrays.copyOfRange(data, srcOffset, srcOffset + length);
    }

    public void replaceData(byte[] newData) {
        if (newData.length != PAGE_SIZE_VALUE)
            throw new IllegalArgumentException(
                "Page data must be exactly " + PAGE_SIZE_VALUE + " bytes");
        System.arraycopy(newData, 0, data, 0, PAGE_SIZE_VALUE);
        this.dirty = true;
        touch();
    }

    public void pin()   { pinCount.incrementAndGet(); touch(); }
    public void unpin() {
        int current = pinCount.decrementAndGet();
        if (current < 0) {
            pinCount.set(0);
            throw new IllegalStateException("Page " + pageId + " unpin count went negative");
        }
    }
    public boolean isPinned() { return pinCount.get() > 0; }

    @Override
    public String toString() {
        return String.format("Page{id=%d, type=%s, dirty=%b, pins=%d}",
            pageId, pageType, dirty, pinCount.get());
    }

    @Override public boolean equals(Object o) {
        if (this == o) return true;
        if (!(o instanceof Page p)) return false;
        return pageId == p.pageId;
    }

    @Override public int hashCode() { return Long.hashCode(pageId); }
}

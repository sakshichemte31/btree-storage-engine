package com.btree.engine;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;

/**
 * Serializes/deserializes Page objects to/from raw byte arrays.
 * All size constants are derived from Page.getPageSize() — no literals.
 *
 * Page layout (PAGE_SIZE bytes total):
 *   [0-7]   page_id      (long,  8 bytes)
 *   [8-11]  page_type    (int,   4 bytes)
 *   [12-15] checksum     (int,   4 bytes)
 *   [16-19] data_length  (int,   4 bytes)
 *   [20-23] reserved     (int,   4 bytes)
 *   [24..]  body         (PAGE_SIZE - 24 bytes)
 */
public class PageSerializer {

    public static final int HEADER_SIZE      = 24;
    public static final int OFFSET_PAGE_ID   = 0;
    public static final int OFFSET_PAGE_TYPE = 8;
    public static final int OFFSET_CHECKSUM  = 12;
    public static final int OFFSET_DATA_LEN  = 16;
    public static final int OFFSET_RESERVED  = 20;
    public static final int OFFSET_BODY      = HEADER_SIZE;

    // Computed live from the configured page size
    public static int bodySize() { return Page.getPageSize() - HEADER_SIZE; }

    /** Alias for bodySize() — kept for test compatibility. */
    public static final int BODY_SIZE = Page.getPageSize() - HEADER_SIZE;

    private PageSerializer() {}

    public static byte[] serialize(Page page) {
        int pageSize = Page.getPageSize();
        int bodySize = pageSize - HEADER_SIZE;
        ByteBuffer buf = ByteBuffer.allocate(pageSize).order(ByteOrder.BIG_ENDIAN);
        byte[] raw = page.getRawData();

        int checksum = computeChecksum(raw, OFFSET_BODY, bodySize);

        buf.putLong(OFFSET_PAGE_ID,   page.getPageId());
        buf.putInt(OFFSET_PAGE_TYPE,  page.getPageType().code);
        buf.putInt(OFFSET_CHECKSUM,   checksum);
        buf.putInt(OFFSET_DATA_LEN,   bodySize);
        buf.putInt(OFFSET_RESERVED,   0);

        buf.position(OFFSET_BODY);
        buf.put(raw, OFFSET_BODY, bodySize);

        return buf.array();
    }

    public static Page deserialize(byte[] bytes) {
        int pageSize = Page.getPageSize();
        if (bytes == null || bytes.length != pageSize)
            throw new IllegalArgumentException(
                "Expected exactly " + pageSize + " bytes, got " +
                (bytes == null ? "null" : bytes.length));

        ByteBuffer buf = ByteBuffer.wrap(bytes).order(ByteOrder.BIG_ENDIAN);
        long pageId      = buf.getLong(OFFSET_PAGE_ID);
        int  typeCode    = buf.getInt(OFFSET_PAGE_TYPE);
        int  storedCksum = buf.getInt(OFFSET_CHECKSUM);
        buf.getInt(OFFSET_DATA_LEN);
        int  reserved    = buf.getInt(OFFSET_RESERVED);

        if (reserved != 0)
            throw new PageCorruptedException(pageId, "Reserved bytes non-zero: " + reserved);

        int bodySize      = pageSize - HEADER_SIZE;
        int computedCksum = computeChecksum(bytes, OFFSET_BODY, bodySize);
        if (storedCksum != computedCksum)
            throw new PageCorruptedException(pageId,
                String.format("Checksum mismatch: stored=0x%08x computed=0x%08x",
                    storedCksum, computedCksum));

        return new Page(pageId, Page.PageType.fromCode(typeCode), bytes);
    }

    public static Page deserializeUnchecked(byte[] bytes) {
        ByteBuffer buf = ByteBuffer.wrap(bytes).order(ByteOrder.BIG_ENDIAN);
        long pageId  = buf.getLong(OFFSET_PAGE_ID);
        int  typeCode = buf.getInt(OFFSET_PAGE_TYPE);
        return new Page(pageId, Page.PageType.fromCode(typeCode), bytes);
    }

    static int computeChecksum(byte[] data, int offset, int length) {
        int sum = 0;
        for (int i = offset; i < offset + length; i++)
            sum = Integer.rotateLeft(sum, 5) ^ (data[i] & 0xFF);
        return sum;
    }

    public static class PageCorruptedException extends RuntimeException {
        private final long pageId;
        public PageCorruptedException(long pageId, String message) {
            super("Page " + pageId + " is corrupted: " + message);
            this.pageId = pageId;
        }
        public long getPageId() { return pageId; }
    }
}

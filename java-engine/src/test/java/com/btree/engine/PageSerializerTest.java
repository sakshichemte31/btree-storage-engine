package com.btree.engine;

import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class PageSerializerTest {

    @Test
    void testRoundTrip() {
        Page original = new Page(99L, Page.PageType.LEAF);
        byte[] testData = new byte[]{10, 20, 30};
        original.write(testData, PageSerializer.OFFSET_BODY, testData.length);

        byte[] serialized = PageSerializer.serialize(original);
        assertEquals(Page.PAGE_SIZE, serialized.length);

        Page restored = PageSerializer.deserialize(serialized);
        assertEquals(original.getPageId(),   restored.getPageId());
        assertEquals(original.getPageType(), restored.getPageType());

        byte[] readBack = restored.read(PageSerializer.OFFSET_BODY, testData.length);
        assertArrayEquals(testData, readBack);
    }

    @Test
    void testChecksumMismatch() {
        Page page = new Page(1L, Page.PageType.INTERNAL);
        byte[] bytes = PageSerializer.serialize(page);

        // Corrupt a body byte
        bytes[PageSerializer.OFFSET_BODY + 100] ^= 0xFF;

        assertThrows(PageSerializer.PageCorruptedException.class,
            () -> PageSerializer.deserialize(bytes));
    }

    @Test
    void testInternalPageRoundTrip() {
        Page page = new Page(7L, Page.PageType.INTERNAL);
        byte[] bytes = PageSerializer.serialize(page);
        Page restored = PageSerializer.deserialize(bytes);
        assertEquals(Page.PageType.INTERNAL, restored.getPageType());
        assertEquals(7L, restored.getPageId());
    }

    @Test
    void testDeserializeWrongSizeThrows() {
        assertThrows(IllegalArgumentException.class,
            () -> PageSerializer.deserialize(new byte[100]));
        assertThrows(IllegalArgumentException.class,
            () -> PageSerializer.deserialize(null));
    }

    @Test
    void testUncheckedDeserialize() {
        Page page = new Page(5L, Page.PageType.FREE);
        byte[] bytes = PageSerializer.serialize(page);
        // corrupt checksum
        bytes[PageSerializer.OFFSET_CHECKSUM] ^= 0xFF;

        // unchecked should NOT throw
        Page restored = assertDoesNotThrow(() -> PageSerializer.deserializeUnchecked(bytes));
        assertEquals(5L, restored.getPageId());
    }

    @Test
    void testChecksumConsistency() {
        byte[] data = new byte[PageSerializer.BODY_SIZE];
        for (int i = 0; i < data.length; i++) data[i] = (byte) i;

        int c1 = PageSerializer.computeChecksum(data, 0, data.length);
        int c2 = PageSerializer.computeChecksum(data, 0, data.length);
        assertEquals(c1, c2);

        data[0] ^= 0x01;
        int c3 = PageSerializer.computeChecksum(data, 0, data.length);
        assertNotEquals(c1, c3);
    }
}

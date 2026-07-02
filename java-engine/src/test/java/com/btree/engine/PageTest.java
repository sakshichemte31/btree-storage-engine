package com.btree.engine;

import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class PageTest {

    @Test
    void testPageCreation() {
        Page page = new Page(42L, Page.PageType.LEAF);
        assertEquals(42L, page.getPageId());
        assertEquals(Page.PageType.LEAF, page.getPageType());
        assertFalse(page.isDirty());
        assertEquals(0, page.getPinCount());
    }

    @Test
    void testPageSize() {
        Page page = new Page(1L, Page.PageType.INTERNAL);
        assertEquals(Page.PAGE_SIZE, page.getData().length);
    }

    @Test
    void testPinUnpin() {
        Page page = new Page(1L, Page.PageType.LEAF);
        page.pin();
        assertTrue(page.isPinned());
        assertEquals(1, page.getPinCount());
        page.pin();
        assertEquals(2, page.getPinCount());
        page.unpin();
        assertEquals(1, page.getPinCount());
        page.unpin();
        assertFalse(page.isPinned());
    }

    @Test
    void testUnpinBelowZeroThrows() {
        Page page = new Page(1L, Page.PageType.LEAF);
        assertThrows(IllegalStateException.class, page::unpin);
    }

    @Test
    void testWriteAndRead() {
        Page page = new Page(1L, Page.PageType.LEAF);
        byte[] data = new byte[]{1, 2, 3, 4, 5};
        page.write(data, PageSerializer.OFFSET_BODY, data.length);
        assertTrue(page.isDirty());

        byte[] readBack = page.read(PageSerializer.OFFSET_BODY, data.length);
        assertArrayEquals(data, readBack);
    }

    @Test
    void testWriteOutOfBoundsThrows() {
        Page page = new Page(1L, Page.PageType.LEAF);
        byte[] data = new byte[10];
        assertThrows(IndexOutOfBoundsException.class,
            () -> page.write(data, Page.PAGE_SIZE - 5, 10));
    }

    @Test
    void testReplaceDataWrongSizeThrows() {
        Page page = new Page(1L, Page.PageType.LEAF);
        assertThrows(IllegalArgumentException.class,
            () -> page.replaceData(new byte[100]));
    }

    @Test
    void testDirtyBitSetOnWrite() {
        Page page = new Page(1L, Page.PageType.LEAF);
        assertFalse(page.isDirty());
        page.write(new byte[]{0x42}, 100, 1);
        assertTrue(page.isDirty());
    }

    @Test
    void testPageTypes() {
        assertEquals(Page.PageType.LEAF,     Page.PageType.fromCode(0));
        assertEquals(Page.PageType.INTERNAL, Page.PageType.fromCode(1));
        assertEquals(Page.PageType.FREE,     Page.PageType.fromCode(2));
        assertThrows(IllegalArgumentException.class, () -> Page.PageType.fromCode(99));
    }
}

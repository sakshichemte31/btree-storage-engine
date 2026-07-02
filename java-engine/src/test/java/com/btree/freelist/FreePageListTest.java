package com.btree.freelist;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.util.Optional;

import static org.assertj.core.api.Assertions.*;

class FreePageListTest {

    @TempDir Path tempDir;
    private FreePageList list;

    @BeforeEach
    void setUp() throws Exception {
        list = new FreePageList();
        var pathField = FreePageList.class.getDeclaredField("storagePath");
        pathField.setAccessible(true);
        pathField.set(list, tempDir.toString());

        var maxField = FreePageList.class.getDeclaredField("maxSize");
        maxField.setAccessible(true);
        maxField.set(list, 100);

        list.load();
    }

    @Test
    void pollOnEmptyListReturnsEmpty() {
        assertThat(list.poll()).isEmpty();
    }

    @Test
    void freeAndPollReturnsPage() {
        list.free(42L);
        Optional<Long> result = list.poll();
        assertThat(result).contains(42L);
    }

    @Test
    void pollIsLIFO() {
        list.free(1L);
        list.free(2L);
        list.free(3L);
        // LIFO: last freed is first polled
        assertThat(list.poll()).contains(3L);
        assertThat(list.poll()).contains(2L);
        assertThat(list.poll()).contains(1L);
    }

    @Test
    void sizeTracksCorrectly() {
        assertThat(list.size()).isEqualTo(0);
        list.free(10L);
        list.free(20L);
        assertThat(list.size()).isEqualTo(2);
        list.poll();
        assertThat(list.size()).isEqualTo(1);
    }

    @Test
    void statsAccumulate() {
        list.free(1L);
        list.free(2L);
        list.poll();

        assertThat(list.getTotalFreed()).isEqualTo(2);
        assertThat(list.getTotalRecycled()).isEqualTo(1);
        assertThat(list.getReuseRate()).isEqualTo(50.0);
    }

    @Test
    void doesNotExceedMaxSize() throws Exception {
        var maxField = FreePageList.class.getDeclaredField("maxSize");
        maxField.setAccessible(true);
        maxField.set(list, 3);

        list.free(1L);
        list.free(2L);
        list.free(3L);
        list.free(4L); // should be silently dropped

        assertThat(list.size()).isEqualTo(3);
    }

    @Test
    void persistAndReload() {
        list.free(111L);
        list.free(222L);
        list.persist();

        FreePageList reloaded = new FreePageList();
        try {
            var pathField = FreePageList.class.getDeclaredField("storagePath");
            pathField.setAccessible(true);
            pathField.set(reloaded, tempDir.toString());
            var maxField = FreePageList.class.getDeclaredField("maxSize");
            maxField.setAccessible(true);
            maxField.set(reloaded, 100);
        } catch (Exception e) { throw new RuntimeException(e); }

        reloaded.load();
        assertThat(reloaded.size()).isEqualTo(2);
        assertThat(reloaded.poll()).isPresent();
        assertThat(reloaded.poll()).isPresent();
        assertThat(reloaded.poll()).isEmpty();
    }
}

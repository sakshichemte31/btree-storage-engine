package com.btree.engine;

import org.junit.jupiter.api.*;
import org.junit.jupiter.api.io.TempDir;

import com.btree.bloom.BloomFilter;
import com.btree.freelist.FreePageList;
import java.io.IOException;
import java.nio.file.Path;
import java.util.List;

import static org.assertj.core.api.Assertions.*;

/**
 * Integration tests for BPlusTree — no Spring context, wires components manually.
 */
class BPlusTreeTest {

    @TempDir Path tempDir;

    private EngineConfig  cfg;
    private DiskManager   disk;
    private com.btree.buffer.BufferPool pool;
    private com.btree.wal.WalManager    wal;
    private BPlusTree     tree;
    private BloomFilter   bloom;
    private FreePageList  freeList;

    @BeforeEach
    void setUp() throws Exception {
        // Minimal EngineConfig with sensible test values
        cfg  = new EngineConfig();
        cfg.setPageSizeForTest(4096);
        cfg.setBufferPoolCapacityForTest(64);
        cfg.setTreeOrderForTest(8);       // small order for fast splits in tests
        cfg.setTreeMinKeysForTest(3);
        cfg.setBenchmarkTotalOpsForTest(100);
        cfg.setBenchmarkReportIntervalForTest(10);
        cfg.setSearchTargetMsForTest(100.0);
        cfg.setServerPortForTest(8080);
        cfg.applyForTest(tempDir.toString(), tempDir.resolve("wal").toString());

        disk = new DiskManager(cfg);
        disk.setStoragePathForTest(tempDir.toString());
        disk.initForTest();

        pool = new com.btree.buffer.BufferPool(disk, cfg);
        pool.init();

        wal  = new com.btree.wal.WalManager(disk);
        wal.setWalPathForTest(tempDir.resolve("wal").toString());
        wal.init();

        bloom    = new BloomFilter();
        // inject test config into bloom via reflection
        var capF = BloomFilter.class.getDeclaredField("expectedKeys");
        capF.setAccessible(true); capF.set(bloom, 10_000);
        var fprF = BloomFilter.class.getDeclaredField("targetFpr");
        fprF.setAccessible(true); fprF.set(bloom, 0.01);

        freeList = new FreePageList();
        var pathF = FreePageList.class.getDeclaredField("storagePath");
        pathF.setAccessible(true); pathF.set(freeList, tempDir.toString());
        var maxF = FreePageList.class.getDeclaredField("maxSize");
        maxF.setAccessible(true); maxF.set(freeList, 10_000);
        freeList.load();

        tree = new BPlusTree(pool, disk, wal, cfg, bloom, freeList);
        tree.init();
    }

    @AfterEach
    void tearDown() throws Exception {
        pool.flushAll();
        wal.close();
        disk.close();
    }

    // ── Basic insert + search ──────────────────────────────────────────────────

    @Test
    void insertAndSearchSingleKey() throws IOException {
        tree.insert(42L, "hello".getBytes());
        byte[] result = tree.search(42L);
        assertThat(result).isNotNull();
        assertThat(new String(result).trim().replace("\0","")).isEqualTo("hello");
    }

    @Test
    void searchMissingKeyReturnsNull() throws IOException {
        assertThat(tree.search(999L)).isNull();
    }

    @Test
    void insertDuplicateKeyOverwrites() throws IOException {
        tree.insert(1L, "first".getBytes());
        tree.insert(1L, "second".getBytes());
        byte[] result = tree.search(1L);
        assertThat(new String(result).trim().replace("\0","")).isEqualTo("second");
    }

    // ── Many inserts triggering splits ────────────────────────────────────────

    @Test
    void insertManyKeysAndSearchAll() throws IOException {
        int n = 100;
        for (int i = 1; i <= n; i++) {
            tree.insert(i, ("v" + i).getBytes());
        }
        for (int i = 1; i <= n; i++) {
            byte[] r = tree.search(i);
            assertThat(r).withFailMessage("Missing key " + i).isNotNull();
        }
    }

    @Test
    void insertRandomOrderAndSearchAll() throws IOException {
        long[] keys = {50, 10, 90, 30, 70, 20, 60, 40, 80, 5};
        for (long k : keys) tree.insert(k, ("val" + k).getBytes());
        for (long k : keys) assertThat(tree.search(k)).isNotNull();
    }

    // ── Range search ──────────────────────────────────────────────────────────

    @Test
    void rangeSearchReturnsCorrectResults() throws IOException {
        for (int i = 1; i <= 20; i++) tree.insert(i, ("v" + i).getBytes());
        List<byte[]> results = tree.rangeSearch(5, 10);
        assertThat(results).hasSize(6);   // keys 5,6,7,8,9,10
    }

    @Test
    void rangeSearchEmptyRange() throws IOException {
        tree.insert(1L, "a".getBytes());
        tree.insert(100L, "b".getBytes());
        List<byte[]> results = tree.rangeSearch(50, 60);
        assertThat(results).isEmpty();
    }

    // ── Delete ────────────────────────────────────────────────────────────────

    @Test
    void deleteExistingKey() throws IOException {
        tree.insert(7L, "seven".getBytes());
        assertThat(tree.search(7L)).isNotNull();
        tree.delete(7L);
        assertThat(tree.search(7L)).isNull();
    }

    @Test
    void deleteMissingKeyIsNoOp() throws IOException {
        assertThatCode(() -> tree.delete(999L)).doesNotThrowAnyException();
    }

    @Test
    void insertDeleteInsertSameKey() throws IOException {
        tree.insert(5L, "first".getBytes());
        tree.delete(5L);
        tree.insert(5L, "second".getBytes());
        byte[] r = tree.search(5L);
        assertThat(r).isNotNull();
        assertThat(new String(r).trim().replace("\0","")).isEqualTo("second");
    }

    // ── Sequential integrity after many deletes ───────────────────────────────

    @Test
    void deleteHalfAndVerifyRest() throws IOException {
        int n = 50;
        for (int i = 1; i <= n; i++) tree.insert(i, ("v" + i).getBytes());
        for (int i = 1; i <= n; i += 2) tree.delete(i);  // delete odds
        for (int i = 2; i <= n; i += 2) assertThat(tree.search(i)).isNotNull();
        for (int i = 1; i <= n; i += 2) assertThat(tree.search(i)).isNull();
    }
}

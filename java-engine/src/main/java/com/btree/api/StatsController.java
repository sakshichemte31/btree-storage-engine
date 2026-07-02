package com.btree.api;

import com.btree.bloom.BloomFilter;
import com.btree.buffer.BufferPool;
import com.btree.engine.DiskManager;
import com.btree.engine.EngineConfig;
import com.btree.freelist.FreePageList;
import com.btree.txn.TransactionManager;
import com.btree.wal.WalManager;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.io.IOException;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * GET /api/stats/full  — everything in one payload for the dashboard
 */
@RestController
@RequestMapping("/api/stats")
@CrossOrigin(origins = "*")
public class StatsController {

    private final BufferPool        bufferPool;
    private final DiskManager       diskManager;
    private final WalManager        walManager;
    private final BloomFilter       bloom;
    private final FreePageList      freeList;
    private final TransactionManager txnMgr;
    private final EngineConfig      cfg;

    public StatsController(BufferPool bufferPool, DiskManager diskManager,
                            WalManager walManager, BloomFilter bloom,
                            FreePageList freeList, TransactionManager txnMgr,
                            EngineConfig cfg) {
        this.bufferPool  = bufferPool;
        this.diskManager = diskManager;
        this.walManager  = walManager;
        this.bloom       = bloom;
        this.freeList    = freeList;
        this.txnMgr      = txnMgr;
        this.cfg         = cfg;
    }

    @GetMapping
    public ResponseEntity<Map<String, Object>> stats() throws IOException {
        int pageSize = cfg.getPageSize();
        Map<String, Object> s = new LinkedHashMap<>();

        // Buffer pool
        Map<String, Object> bp = new LinkedHashMap<>();
        bp.put("hitCount",       bufferPool.getHitCount());
        bp.put("missCount",      bufferPool.getMissCount());
        bp.put("evictionCount",  bufferPool.getEvictionCount());
        bp.put("hitRate",        String.format("%.4f", bufferPool.getHitRate()));
        bp.put("poolSize",       bufferPool.getPoolSize());
        bp.put("capacity",       bufferPool.getCapacity());
        s.put("bufferPool", bp);

        // WAL
        Map<String, Object> wal = new LinkedHashMap<>();
        wal.put("walSizeBytes",            walManager.getWalSizeBytes());
        wal.put("writeAmplificationBytes", walManager.getWriteAmplificationBytes());
        s.put("wal", wal);

        // Storage
        Map<String, Object> storage = new LinkedHashMap<>();
        storage.put("pageCount",     diskManager.getPageCount());
        storage.put("pageSizeBytes", pageSize);
        storage.put("totalBytes",    diskManager.getPageCount() * (long) pageSize);
        s.put("storage", storage);

        // Bloom filter
        Map<String, Object> bf = new LinkedHashMap<>();
        bf.put("insertCount",     bloom.getInsertCount());
        bf.put("savedLookupPct",  String.format("%.2f", bloom.getSavedLookupPct()));
        bf.put("estimatedFpr",    String.format("%.6f", bloom.estimatedFpr()));
        bf.put("memoryKB",        String.format("%.2f", bloom.getNumBits() / 8192.0));
        s.put("bloomFilter", bf);

        // Free page list
        s.put("freePageList", freeList.getStats());

        // Transactions
        s.put("transactions", txnMgr.getStats());

        return ResponseEntity.ok(s);
    }

    @GetMapping("/full")
    public ResponseEntity<Map<String, Object>> full() throws IOException {
        return stats();
    }
}

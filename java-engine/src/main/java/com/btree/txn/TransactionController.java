package com.btree.txn;

import com.btree.engine.EngineConfig;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.ResponseEntity;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.web.bind.annotation.*;

import java.io.IOException;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * REST endpoints for explicit multi-statement transactions.
 *
 * POST /api/txn/begin                         → {txnId}
 * POST /api/txn/{id}/insert  {key, value}     → ok
 * POST /api/txn/{id}/delete  {key}            → ok
 * GET  /api/txn/{id}/search  ?key=N           → {value}
 * POST /api/txn/{id}/commit                   → result
 * POST /api/txn/{id}/rollback                 → result
 * GET  /api/txn/stats                         → counters
 * POST /api/txn/batch        [{op,key,value}] → commit many in one shot
 */
@RestController
@RequestMapping("/api/txn")
@CrossOrigin(origins = "*")
public class TransactionController {

    private final TransactionManager txnMgr;

    @Value("${btree.txn.timeout-ms:60000}")
    private long txnTimeoutMs;

    public TransactionController(TransactionManager txnMgr) {
        this.txnMgr = txnMgr;
    }

    // ── BEGIN ─────────────────────────────────────────────────────────────────

    @PostMapping("/begin")
    public ResponseEntity<Map<String, Object>> begin() {
        long txnId = txnMgr.begin();
        return ResponseEntity.ok(Map.of(
            "txnId",   txnId,
            "status",  "ACTIVE",
            "message", "Transaction started. Use txnId for subsequent operations."
        ));
    }

    // ── INSERT ────────────────────────────────────────────────────────────────

    @PostMapping("/{txnId}/insert")
    public ResponseEntity<Map<String, Object>> insert(
            @PathVariable long txnId,
            @RequestBody Map<String, Object> body) {
        long   key   = ((Number) body.get("key")).longValue();
        String value = String.valueOf(body.getOrDefault("value", ""));
        txnMgr.insert(txnId, key, value.getBytes());
        return ResponseEntity.ok(Map.of(
            "txnId",  txnId,
            "staged", "INSERT key=" + key,
            "note",   "Write buffered — not visible until COMMIT"
        ));
    }

    // ── DELETE ────────────────────────────────────────────────────────────────

    @PostMapping("/{txnId}/delete")
    public ResponseEntity<Map<String, Object>> delete(
            @PathVariable long txnId,
            @RequestBody Map<String, Object> body) {
        long key = ((Number) body.get("key")).longValue();
        txnMgr.delete(txnId, key);
        return ResponseEntity.ok(Map.of(
            "txnId",  txnId,
            "staged", "DELETE key=" + key
        ));
    }

    // ── SEARCH (read-your-own-writes) ─────────────────────────────────────────

    @GetMapping("/{txnId}/search")
    public ResponseEntity<Map<String, Object>> search(
            @PathVariable long txnId,
            @RequestParam long key) throws IOException {
        byte[] val = txnMgr.search(txnId, key);
        Map<String, Object> resp = new LinkedHashMap<>();
        resp.put("txnId", txnId);
        resp.put("key",   key);
        resp.put("found", val != null);
        if (val != null) resp.put("value", new String(val).trim().replace("\0", ""));
        return ResponseEntity.ok(resp);
    }

    // ── COMMIT ────────────────────────────────────────────────────────────────

    @PostMapping("/{txnId}/commit")
    public ResponseEntity<Map<String, Object>> commit(@PathVariable long txnId) throws IOException {
        TransactionManager.TxnResult result = txnMgr.commit(txnId);
        return ResponseEntity.ok(Map.of(
            "txnId",      result.txnId(),
            "committed",  result.committed(),
            "writes",     result.writes(),
            "deletes",    result.deletes(),
            "durationMs", result.durationMs(),
            "message",    result.message()
        ));
    }

    // ── ROLLBACK ──────────────────────────────────────────────────────────────

    @PostMapping("/{txnId}/rollback")
    public ResponseEntity<Map<String, Object>> rollback(@PathVariable long txnId) {
        TransactionManager.TxnResult result = txnMgr.rollback(txnId);
        return ResponseEntity.ok(Map.of(
            "txnId",     result.txnId(),
            "committed", result.committed(),
            "discarded", result.discarded(),
            "durationMs",result.durationMs(),
            "message",   result.message()
        ));
    }

    // ── BATCH (begin + many ops + commit in one HTTP call) ────────────────────

    @PostMapping("/batch")
    public ResponseEntity<Map<String, Object>> batch(
            @RequestBody List<Map<String, Object>> ops) throws IOException {
        long txnId = txnMgr.begin();
        int staged = 0;
        for (Map<String, Object> op : ops) {
            String type = String.valueOf(op.getOrDefault("op", "")).toUpperCase();
            long   key  = ((Number) op.get("key")).longValue();
            switch (type) {
                case "INSERT" -> {
                    String val = String.valueOf(op.getOrDefault("value", ""));
                    txnMgr.insert(txnId, key, val.getBytes());
                    staged++;
                }
                case "DELETE" -> { txnMgr.delete(txnId, key); staged++; }
                default -> throw new IllegalArgumentException("Unknown op: " + type);
            }
        }
        TransactionManager.TxnResult result = txnMgr.commit(txnId);
        return ResponseEntity.ok(Map.of(
            "txnId",      txnId,
            "staged",     staged,
            "committed",  result.committed(),
            "writes",     result.writes(),
            "deletes",    result.deletes(),
            "durationMs", result.durationMs()
        ));
    }

    // ── STATS ─────────────────────────────────────────────────────────────────

    @GetMapping("/stats")
    public ResponseEntity<Map<String, Object>> stats() {
        return ResponseEntity.ok(txnMgr.getStats());
    }

    // ── TIMEOUT SCHEDULER ─────────────────────────────────────────────────────

    @Scheduled(fixedDelayString = "${btree.txn.cleanup-interval-ms:30000}")
    public void cleanupStaleTxns() {
        int timedOut = txnMgr.timeoutStale(txnTimeoutMs);
        if (timedOut > 0) {
            System.out.println("[TxnManager] Timed out " + timedOut + " stale transactions");
        }
    }
}

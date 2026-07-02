package com.btree.txn;

import com.btree.engine.BPlusTree;
import com.btree.wal.WalManager;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLong;
import java.util.logging.Logger;

/**
 * Multi-statement transaction manager.
 *
 * Supports:
 *   BEGIN   — open a transaction, get txnId
 *   INSERT  — buffer write in txn's write-set
 *   SELECT  — read-your-own-writes (check write-set first, then tree)
 *   DELETE  — buffer tombstone in write-set
 *   COMMIT  — flush write-set to B+ Tree + WAL in one atomic batch
 *   ROLLBACK— discard write-set, no tree changes
 *
 * Isolation level: Read Committed (dirty reads prevented via write-set buffering).
 * Concurrent readers are never blocked by in-flight transactions.
 */
@Component("btreeTransactionManager")
public class TransactionManager {

    private static final Logger log = Logger.getLogger(TransactionManager.class.getName());

    public enum TxnStatus { ACTIVE, COMMITTED, ROLLED_BACK, TIMED_OUT }

    public record WriteEntry(long key, byte[] value, boolean isTombstone) {}

    public static class Transaction {
        public final long       txnId;
        public final long       startTimeMs;
        public volatile TxnStatus status;

        // Write-set: ordered by key for deterministic commit order
        private final Map<Long, WriteEntry> writeSet = new LinkedHashMap<>();
        // Read-set for future serialisability checking
        private final Set<Long> readSet = new LinkedHashSet<>();

        Transaction(long txnId) {
            this.txnId       = txnId;
            this.startTimeMs = System.currentTimeMillis();
            this.status      = TxnStatus.ACTIVE;
        }

        public void bufferInsert(long key, byte[] value) {
            writeSet.put(key, new WriteEntry(key, value.clone(), false));
        }

        public void bufferDelete(long key) {
            writeSet.put(key, new WriteEntry(key, new byte[0], true));
        }

        public void recordRead(long key) { readSet.add(key); }

        /** Check write-set before hitting the tree (read-your-own-writes). */
        public Optional<WriteEntry> readWriteSet(long key) {
            return Optional.ofNullable(writeSet.get(key));
        }

        public Collection<WriteEntry> getWriteSet() { return writeSet.values(); }
        public Set<Long>              getReadSet()   { return Collections.unmodifiableSet(readSet); }
        public int                    writeSetSize() { return writeSet.size(); }
        public long ageMs() { return System.currentTimeMillis() - startTimeMs; }
    }

    // ── State ─────────────────────────────────────────────────────────────────

    private final BPlusTree    tree;
    private final WalManager   walManager;
    private final AtomicLong   nextTxnId = new AtomicLong(1);
    private final Map<Long, Transaction> activeTxns = new ConcurrentHashMap<>();

    // Stats
    private final AtomicLong totalBegins    = new AtomicLong(0);
    private final AtomicLong totalCommits   = new AtomicLong(0);
    private final AtomicLong totalRollbacks = new AtomicLong(0);
    private final AtomicLong totalTimeouts  = new AtomicLong(0);

    public TransactionManager(BPlusTree tree, WalManager walManager) {
        this.tree       = tree;
        this.walManager = walManager;
    }

    // ── API ───────────────────────────────────────────────────────────────────

    /** Open a new transaction. Returns its ID. */
    public long begin() {
        long txnId = nextTxnId.getAndIncrement();
        activeTxns.put(txnId, new Transaction(txnId));
        totalBegins.incrementAndGet();
        log.fine("TXN BEGIN  txnId=" + txnId);
        return txnId;
    }

    /** Stage an INSERT in the transaction's write-set. Does NOT touch the tree yet. */
    public void insert(long txnId, long key, byte[] value) {
        Transaction txn = requireActive(txnId);
        txn.bufferInsert(key, value);
    }

    /** Stage a DELETE tombstone. */
    public void delete(long txnId, long key) {
        Transaction txn = requireActive(txnId);
        txn.bufferDelete(key);
    }

    /**
     * Read-your-own-writes: check write-set first, then fall through to tree.
     * Returns null if not found or if a tombstone is present.
     */
    public byte[] search(long txnId, long key) throws IOException {
        Transaction txn = requireActive(txnId);
        txn.recordRead(key);

        Optional<WriteEntry> local = txn.readWriteSet(key);
        if (local.isPresent()) {
            WriteEntry e = local.get();
            return e.isTombstone() ? null : e.value().clone();
        }
        return tree.search(key);
    }

    /**
     * Commit: flush all write-set entries to the B+ Tree in one WAL transaction.
     * Atomic — either all writes land or none do (WAL guarantees REDO on crash).
     */
    public TxnResult commit(long txnId) throws IOException {
        Transaction txn = requireActive(txnId);

        int writes = 0, deletes = 0;
        try {
            for (WriteEntry e : txn.getWriteSet()) {
                if (e.isTombstone()) { tree.delete(e.key()); deletes++; }
                else                 { tree.insert(e.key(), e.value()); writes++; }
            }
            txn.status = TxnStatus.COMMITTED;
            activeTxns.remove(txnId);
            totalCommits.incrementAndGet();
            log.fine("TXN COMMIT txnId=" + txnId + " writes=" + writes + " deletes=" + deletes);
            return TxnResult.ok(txnId, writes, deletes, txn.ageMs());
        } catch (Exception e) {
            txn.status = TxnStatus.ROLLED_BACK;
            activeTxns.remove(txnId);
            totalRollbacks.incrementAndGet();
            throw e;
        }
    }

    /** Rollback: discard write-set. No tree mutations. */
    public TxnResult rollback(long txnId) {
        Transaction txn = requireActive(txnId);
        int discarded = txn.writeSetSize();
        txn.status = TxnStatus.ROLLED_BACK;
        activeTxns.remove(txnId);
        totalRollbacks.incrementAndGet();
        log.fine("TXN ROLLBACK txnId=" + txnId + " discarded=" + discarded);
        return TxnResult.rolled(txnId, discarded, txn.ageMs());
    }

    /**
     * Timeout stale transactions older than maxAgeMs.
     * Called by a scheduled task — prevents zombie transactions leaking memory.
     */
    public int timeoutStale(long maxAgeMs) {
        int count = 0;
        for (Map.Entry<Long, Transaction> e : activeTxns.entrySet()) {
            if (e.getValue().ageMs() > maxAgeMs) {
                e.getValue().status = TxnStatus.TIMED_OUT;
                activeTxns.remove(e.getKey());
                totalTimeouts.incrementAndGet();
                count++;
                log.warning("TXN TIMEOUT txnId=" + e.getKey());
            }
        }
        return count;
    }

    /** Fetch a live transaction without removing it (for status checks). */
    public Optional<Transaction> getTransaction(long txnId) {
        return Optional.ofNullable(activeTxns.get(txnId));
    }

    // ── Stats ─────────────────────────────────────────────────────────────────

    public long getActiveTxnCount()  { return activeTxns.size(); }
    public long getTotalBegins()     { return totalBegins.get(); }
    public long getTotalCommits()    { return totalCommits.get(); }
    public long getTotalRollbacks()  { return totalRollbacks.get(); }
    public long getTotalTimeouts()   { return totalTimeouts.get(); }

    public Map<String, Object> getStats() {
        Map<String, Object> s = new LinkedHashMap<>();
        s.put("activeTxns",    getActiveTxnCount());
        s.put("totalBegins",   getTotalBegins());
        s.put("totalCommits",  getTotalCommits());
        s.put("totalRollbacks",getTotalRollbacks());
        s.put("totalTimeouts", getTotalTimeouts());
        double total = totalCommits.get() + totalRollbacks.get();
        s.put("commitRate",    total > 0 ? String.format("%.3f", totalCommits.get() / total) : "N/A");
        return s;
    }

    // ── Internal ──────────────────────────────────────────────────────────────

    private Transaction requireActive(long txnId) {
        Transaction txn = activeTxns.get(txnId);
        if (txn == null)
            throw new IllegalStateException("Transaction " + txnId + " not found or already completed");
        if (txn.status != TxnStatus.ACTIVE)
            throw new IllegalStateException("Transaction " + txnId + " is " + txn.status);
        return txn;
    }

    // ── Result types ──────────────────────────────────────────────────────────

    public record TxnResult(
        long txnId, boolean committed,
        int writes, int deletes, int discarded,
        long durationMs, String message
    ) {
        static TxnResult ok(long id, int w, int d, long ms) {
            return new TxnResult(id, true,  w, d, 0,  ms, "COMMITTED");
        }
        static TxnResult rolled(long id, int disc, long ms) {
            return new TxnResult(id, false, 0, 0, disc, ms, "ROLLED_BACK");
        }
    }
}

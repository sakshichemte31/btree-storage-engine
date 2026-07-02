package com.btree.bloom;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.util.BitSet;
import java.util.concurrent.atomic.AtomicLong;
import java.util.logging.Logger;

/**
 * Thread-safe Bloom filter for the B+ Tree.
 *
 * Purpose: before hitting the disk for a point lookup, check the Bloom filter.
 * If it says "definitely not present", skip the B+ Tree traversal entirely.
 * False-positive rate is configurable; false negatives are impossible.
 *
 * Uses double-hashing: h(k, i) = h1(k) + i * h2(k)
 *
 * Config:
 *   btree.bloom.capacity         — expected number of inserted keys
 *   btree.bloom.false-positive   — target false-positive rate (e.g. 0.01 = 1%)
 */
@Component
public class BloomFilter {

    private static final Logger log = Logger.getLogger(BloomFilter.class.getName());

    @Value("${btree.bloom.capacity:2000000}")
    private int expectedKeys;

    @Value("${btree.bloom.false-positive:0.01}")
    private double targetFpr;

    private BitSet  bits;
    private int     numBits;
    private int     numHashFns;

    // Stats
    private final AtomicLong insertCount  = new AtomicLong(0);
    private final AtomicLong checkCount   = new AtomicLong(0);
    private final AtomicLong hitCount     = new AtomicLong(0);   // "possibly present"
    private final AtomicLong missCount    = new AtomicLong(0);   // "definitely absent"

    // Called lazily on first use (needs Spring injection to be done first)
    private volatile boolean initialised = false;

    private synchronized void ensureInit() {
        if (initialised) return;
        // Optimal bit count: m = -n * ln(p) / (ln2)^2
        numBits    = optimalBitCount(expectedKeys, targetFpr);
        numHashFns = optimalHashCount(numBits, expectedKeys);
        bits       = new BitSet(numBits);
        initialised = true;
        log.info(String.format(
            "BloomFilter initialised: capacity=%d, fpr=%.3f, bits=%d (%.1f KB), hashFns=%d",
            expectedKeys, targetFpr, numBits, numBits / 8192.0, numHashFns));
    }

    // ── Public API ────────────────────────────────────────────────────────────

    /** Record that a key has been inserted. Must be called on every successful insert. */
    public void add(long key) {
        ensureInit();
        int[] positions = hashPositions(key);
        synchronized (bits) {
            for (int pos : positions) bits.set(pos);
        }
        insertCount.incrementAndGet();
    }

    /**
     * Check whether a key might be present.
     *
     * @return false  → key is DEFINITELY NOT in the tree (safe to skip disk I/O)
     *         true   → key MIGHT be in the tree (proceed with B+ Tree lookup)
     */
    public boolean mightContain(long key) {
        ensureInit();
        int[] positions = hashPositions(key);
        boolean result;
        synchronized (bits) {
            result = true;
            for (int pos : positions) {
                if (!bits.get(pos)) { result = false; break; }
            }
        }
        checkCount.incrementAndGet();
        if (result) hitCount.incrementAndGet();
        else        missCount.incrementAndGet();
        return result;
    }

    /** Reset the filter (e.g. after a full compaction rebuilds the tree). */
    public synchronized void reset() {
        ensureInit();
        synchronized (bits) { bits.clear(); }
        insertCount.set(0);
        log.info("BloomFilter reset");
    }

    // ── Stats ─────────────────────────────────────────────────────────────────

    public long   getInsertCount()  { return insertCount.get(); }
    public long   getCheckCount()   { return checkCount.get(); }
    public long   getHitCount()     { return hitCount.get(); }
    public long   getMissCount()    { return missCount.get(); }
    public int    getNumBits()      { return numBits; }
    public int    getNumHashFns()   { return numHashFns; }
    public double getSavedLookupPct() {
        long total = checkCount.get();
        return total == 0 ? 0.0 : missCount.get() * 100.0 / total;
    }
    public double estimatedFpr() {
        // (1 - e^(-k*n/m))^k
        if (!initialised || insertCount.get() == 0) return 0.0;
        double exp = Math.exp(-numHashFns * (double) insertCount.get() / numBits);
        return Math.pow(1.0 - exp, numHashFns);
    }

    // ── Internal ──────────────────────────────────────────────────────────────

    private int[] hashPositions(long key) {
        int h1 = hash1(key);
        int h2 = hash2(key);
        int[] positions = new int[numHashFns];
        for (int i = 0; i < numHashFns; i++) {
            positions[i] = Math.abs((h1 + i * h2) % numBits);
        }
        return positions;
    }

    /** Murmur3-inspired mix for h1. */
    private int hash1(long key) {
        long h = key * 0xc4ceb9fe1a85ec53L;
        h ^= h >>> 33;
        h *= 0xff51afd7ed558ccdL;
        h ^= h >>> 33;
        return (int)(h & 0x7fffffffL);
    }

    /** FNV-1a inspired for h2 (must be odd to cover all slots). */
    private int hash2(long key) {
        long h = key ^ (key >>> 17);
        h *= 0xbf58476d1ce4e5b9L;
        h ^= h >>> 31;
        // Ensure non-zero and odd
        int result = (int)(h & 0x7fffffffL) | 1;
        return result;
    }

    static int optimalBitCount(int n, double p) {
        return (int) Math.ceil(-n * Math.log(p) / (Math.log(2) * Math.log(2)));
    }

    static int optimalHashCount(int m, int n) {
        return Math.max(1, (int) Math.round((double) m / n * Math.log(2)));
    }
}

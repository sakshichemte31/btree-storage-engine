package com.btree.bloom;

import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * GET  /api/bloom/stats   → filter stats, estimated FPR, saved lookups
 * POST /api/bloom/reset   → clear the filter (use after major compaction)
 * GET  /api/bloom/check?key=N → check if key might exist
 */
@RestController
@RequestMapping("/api/bloom")
@CrossOrigin(origins = "*")
public class BloomController {

    private final BloomFilter bloom;

    public BloomController(BloomFilter bloom) {
        this.bloom = bloom;
    }

    @GetMapping("/stats")
    public ResponseEntity<Map<String, Object>> stats() {
        Map<String, Object> s = new LinkedHashMap<>();
        s.put("insertCount",       bloom.getInsertCount());
        s.put("checkCount",        bloom.getCheckCount());
        s.put("hitCount",          bloom.getHitCount());
        s.put("missCount",         bloom.getMissCount());
        s.put("savedLookupPct",    String.format("%.2f", bloom.getSavedLookupPct()));
        s.put("estimatedFpr",      String.format("%.6f", bloom.estimatedFpr()));
        s.put("numBits",           bloom.getNumBits());
        s.put("numHashFunctions",  bloom.getNumHashFns());
        s.put("memoryKB",          String.format("%.2f", bloom.getNumBits() / 8192.0));
        return ResponseEntity.ok(s);
    }

    @GetMapping("/check")
    public ResponseEntity<Map<String, Object>> check(@RequestParam long key) {
        boolean present = bloom.mightContain(key);
        return ResponseEntity.ok(Map.of(
            "key",          key,
            "mightContain", present,
            "verdict",      present ? "POSSIBLY_PRESENT — proceed with tree lookup"
                                    : "DEFINITELY_ABSENT — disk I/O skipped"
        ));
    }

    @PostMapping("/reset")
    public ResponseEntity<Map<String, Object>> reset() {
        bloom.reset();
        return ResponseEntity.ok(Map.of("message", "Bloom filter reset", "status", "OK"));
    }
}

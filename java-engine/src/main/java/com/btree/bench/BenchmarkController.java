package com.btree.bench;

import com.btree.engine.EngineConfig;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.util.Map;
import java.util.concurrent.CompletableFuture;

/**
 * Benchmark REST endpoint.
 * Count param defaults to configured total-ops — no hardcoded 1_000_000.
 */
@RestController
@RequestMapping("/api/benchmark")
@CrossOrigin(origins = "*")
public class BenchmarkController {

    private final BenchmarkRunner runner;
    private final EngineConfig    engineConfig;

    public BenchmarkController(BenchmarkRunner runner, EngineConfig engineConfig) {
        this.runner       = runner;
        this.engineConfig = engineConfig;
    }

    @PostMapping("/start")
    public ResponseEntity<Map<String, Object>> startBenchmark(
            @RequestParam(defaultValue = "full") String type,
            @RequestParam(required = false) Integer count) {

        // count from request param, fallback to configured value
        int ops = (count != null && count > 0) ? count : engineConfig.getBenchmarkTotalOps();

        CompletableFuture.runAsync(() -> {
            try {
                switch (type.toLowerCase()) {
                    case "sequential" -> runner.runSequential(ops);
                    case "random"     -> runner.runRandom(ops);
                    default           -> runner.runFullBenchmark();
                }
            } catch (Exception e) {
                System.err.println("Benchmark error: " + e.getMessage());
            }
        });

        return ResponseEntity.accepted().body(Map.of(
            "status",     "started",
            "type",       type,
            "ops",        ops,
            "stream",     "/topic/benchmark",
            "reportEvery", engineConfig.getBenchmarkReportInterval(),
            "message",    "Benchmark started. Subscribe to /topic/benchmark for live metrics."
        ));
    }
}

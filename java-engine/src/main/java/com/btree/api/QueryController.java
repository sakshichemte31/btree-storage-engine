package com.btree.api;

import com.btree.engine.EngineConfig;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Core query REST API.
 *
 * POST /api/query    → execute SQL-like statement
 * GET  /api/explain  → return query plan JSON
 * GET  /api/config   → live engine configuration
 * GET  /api/health   → health check
 *
 * Stats are served by StatsController at /api/stats.
 */
@RestController
@RequestMapping("/api")
@CrossOrigin(origins = "*")
public class QueryController {

    private final QueryParser  queryParser;
    private final EngineConfig engineConfig;

    public QueryController(QueryParser queryParser, EngineConfig engineConfig) {
        this.queryParser  = queryParser;
        this.engineConfig = engineConfig;
    }

    @PostMapping("/query")
    public ResponseEntity<Map<String, Object>> executeQuery(@RequestBody Map<String, String> body) {
        String sql = body.getOrDefault("sql", "");
        QueryParser.QueryResult result = queryParser.execute(sql);
        Map<String, Object> response = new LinkedHashMap<>();
        response.put("success", result.success());
        response.put("message", result.message());
        response.put("rows",    result.rows());
        if (result.planJson() != null) response.put("plan", result.planJson());
        return ResponseEntity.ok(response);
    }

    @GetMapping("/explain")
    public ResponseEntity<Map<String, Object>> explain(@RequestParam String sql) {
        String explainSql = sql.trim().toUpperCase().startsWith("EXPLAIN") ? sql : "EXPLAIN " + sql;
        QueryParser.QueryResult result = queryParser.execute(explainSql);
        Map<String, Object> response = new LinkedHashMap<>();
        response.put("success", result.success());
        response.put("plan",    result.planJson() != null ? result.planJson() : Map.of());
        return ResponseEntity.ok(response);
    }

    /**
     * Live engine config — React dashboard reads this on mount.
     * No frontend hardcoding needed.
     */
    @GetMapping("/config")
    public ResponseEntity<Map<String, Object>> config() {
        Map<String, Object> cfg = new LinkedHashMap<>();
        cfg.put("pageSize",               engineConfig.getPageSize());
        cfg.put("bufferPoolCapacity",     engineConfig.getBufferPoolCapacity());
        cfg.put("treeOrder",              engineConfig.getTreeOrder());
        cfg.put("treeMinKeys",            engineConfig.getTreeMinKeys());
        cfg.put("benchmarkTotalOps",      engineConfig.getBenchmarkTotalOps());
        cfg.put("benchmarkReportInterval",engineConfig.getBenchmarkReportInterval());
        cfg.put("searchTargetMs",         engineConfig.getSearchTargetMs());
        cfg.put("serverPort",             engineConfig.getServerPort());
        return ResponseEntity.ok(cfg);
    }

    @GetMapping("/health")
    public ResponseEntity<Map<String, Object>> health() {
        return ResponseEntity.ok(Map.of(
            "status",  "UP",
            "engine",  "B+ Tree Storage Engine v1.0.0"
        ));
    }
}

package com.btree.engine;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Configuration;
import jakarta.annotation.PostConstruct;
import java.util.logging.Logger;

/**
 * EngineConfig — single source of truth for all live engine tuning knobs.
 * Test-friendly: package-private setters allow unit tests without Spring context.
 */
@Configuration
public class EngineConfig {

    private static final Logger log = Logger.getLogger(EngineConfig.class.getName());

    @Value("${btree.page.size:4096}")
    private int pageSize;

    @Value("${btree.buffer-pool.capacity:256}")
    private int bufferPoolCapacity;

    @Value("${btree.tree.order:100}")
    private int treeOrder;

    @Value("${btree.tree.min-keys:40}")
    private int treeMinKeys;

    @Value("${btree.benchmark.total-ops:1000000}")
    private int benchmarkTotalOps;

    @Value("${btree.benchmark.report-interval:1000}")
    private int benchmarkReportInterval;

    @Value("${btree.benchmark.search-target-ms:2.0}")
    private double searchTargetMs;

    @Value("${server.port:8080}")
    private int serverPort;

    @PostConstruct
    public void apply() {
        Page.configure(pageSize);
        log.info(String.format(
            "EngineConfig: pageSize=%d bufferPool=%d order=%d minKeys=%d benchOps=%d target=%.1fms",
            pageSize, bufferPoolCapacity, treeOrder, treeMinKeys, benchmarkTotalOps, searchTargetMs));
    }

    public int    getPageSize()                { return pageSize; }
    public int    getBufferPoolCapacity()      { return bufferPoolCapacity; }
    public int    getTreeOrder()               { return treeOrder; }
    public int    getTreeMinKeys()             { return treeMinKeys; }
    public int    getBenchmarkTotalOps()       { return benchmarkTotalOps; }
    public int    getBenchmarkReportInterval() { return benchmarkReportInterval; }
    public double getSearchTargetMs()          { return searchTargetMs; }
    public int    getServerPort()              { return serverPort; }

    // ── Test-only setters (package-private) ───────────────────────────────────
    void setPageSizeForTest(int v)               { this.pageSize = v; }
    void setBufferPoolCapacityForTest(int v)     { this.bufferPoolCapacity = v; }
    void setTreeOrderForTest(int v)              { this.treeOrder = v; }
    void setTreeMinKeysForTest(int v)            { this.treeMinKeys = v; }
    void setBenchmarkTotalOpsForTest(int v)      { this.benchmarkTotalOps = v; }
    void setBenchmarkReportIntervalForTest(int v){ this.benchmarkReportInterval = v; }
    void setSearchTargetMsForTest(double v)      { this.searchTargetMs = v; }
    void setServerPortForTest(int v)             { this.serverPort = v; }
    void applyForTest(String storagePath, String walPath) { Page.configure(pageSize); }
}

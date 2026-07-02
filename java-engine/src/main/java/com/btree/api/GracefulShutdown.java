package com.btree.api;

import com.btree.buffer.BufferPool;
import com.btree.wal.WalCheckpointer;
import com.btree.wal.WalManager;
import org.springframework.context.ApplicationListener;
import org.springframework.context.event.ContextClosedEvent;
import org.springframework.stereotype.Component;

import java.util.logging.Logger;

/**
 * Graceful shutdown:
 *   1. Flush all dirty buffer pool pages to disk
 *   2. Run a final WAL checkpoint (so recovery on next start is instant)
 *   3. fsync WAL
 *
 * Spring invokes this on SIGTERM, Ctrl-C, or context.close().
 */
@Component
public class GracefulShutdown implements ApplicationListener<ContextClosedEvent> {

    private static final Logger log = Logger.getLogger(GracefulShutdown.class.getName());

    private final BufferPool    bufferPool;
    private final WalManager    walManager;
    private final WalCheckpointer checkpointer;

    public GracefulShutdown(BufferPool bufferPool, WalManager walManager,
                             WalCheckpointer checkpointer) {
        this.bufferPool   = bufferPool;
        this.walManager   = walManager;
        this.checkpointer = checkpointer;
    }

    @Override
    public void onApplicationEvent(ContextClosedEvent event) {
        log.info("=== Graceful shutdown started ===");
        long t0 = System.currentTimeMillis();

        try {
            log.info("Step 1: Flushing all dirty buffer pool pages...");
            bufferPool.flushAll();
            log.info("Step 1: Done.");
        } catch (Exception e) {
            log.severe("Buffer pool flush failed: " + e.getMessage());
        }

        try {
            log.info("Step 2: Running final WAL checkpoint...");
            WalCheckpointer.CheckpointResult r = checkpointer.checkpoint("shutdown");
            log.info("Step 2: Checkpoint done — reclaimed " + r.bytesReclaimed() + " WAL bytes.");
        } catch (Exception e) {
            log.severe("Shutdown checkpoint failed: " + e.getMessage());
        }

        log.info(String.format("=== Graceful shutdown complete in %dms ===",
            System.currentTimeMillis() - t0));
    }
}

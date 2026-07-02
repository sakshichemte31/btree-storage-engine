package com.btree;

import com.btree.wal.WalManager;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.scheduling.annotation.EnableScheduling;

import java.util.logging.Logger;

/**
 * B+ Tree Storage Engine — Spring Boot entry point.
 * @EnableScheduling activates WalCheckpointer and TransactionManager timeouts.
 */
@SpringBootApplication
@EnableScheduling
public class BTreeApplication {

    private static final Logger log = Logger.getLogger(BTreeApplication.class.getName());
    private final WalManager walManager;

    public BTreeApplication(WalManager walManager) {
        this.walManager = walManager;
    }

    public static void main(String[] args) {
        SpringApplication.run(BTreeApplication.class, args);
    }

    @EventListener(ApplicationReadyEvent.class)
    public void onStartup() {
        try {
            log.info("=== B+ Tree Engine: running WAL REDO recovery ===");
            walManager.recover();
            log.info("=== WAL recovery complete — ready ===");
        } catch (Exception e) {
            log.severe("WAL recovery failed: " + e.getMessage());
            throw new RuntimeException("Startup recovery failed", e);
        }
    }
}

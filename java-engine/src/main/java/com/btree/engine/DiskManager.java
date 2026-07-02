package com.btree.engine;

import com.btree.engine.EngineConfig;
import org.springframework.stereotype.Component;

import jakarta.annotation.PostConstruct;
import jakarta.annotation.PreDestroy;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.nio.file.StandardOpenOption;
import java.util.concurrent.atomic.AtomicLong;
import java.util.logging.Logger;
import org.springframework.beans.factory.annotation.Value;

/**
 * Disk I/O via NIO FileChannel exclusively. No RandomAccessFile.
 * Page size read live from EngineConfig.
 */
@Component
public class DiskManager {

    private static final Logger log = Logger.getLogger(DiskManager.class.getName());

    @Value("${btree.storage.path:./data}")
    private String storagePath;

    private final EngineConfig engineConfig;
    private FileChannel fileChannel;
    private final AtomicLong pageCount = new AtomicLong(0);

    public DiskManager(EngineConfig engineConfig) {
        this.engineConfig = engineConfig;
    }

    @PostConstruct
    public void init() throws IOException {
        Path dir    = Paths.get(storagePath);
        Files.createDirectories(dir);
        Path dbFile = dir.resolve("btree.db");

        fileChannel = FileChannel.open(dbFile,
            StandardOpenOption.READ, StandardOpenOption.WRITE, StandardOpenOption.CREATE);

        long fileSize = fileChannel.size();
        pageCount.set(fileSize / engineConfig.getPageSize());

        log.info("DiskManager: " + dbFile.toAbsolutePath()
            + ", pageSize=" + engineConfig.getPageSize()
            + ", existingPages=" + pageCount.get());
    }

    @PreDestroy
    public void close() throws IOException {
        if (fileChannel != null && fileChannel.isOpen()) {
            fileChannel.force(true);
            fileChannel.close();
        }
    }

    public synchronized long allocatePage() { return pageCount.getAndIncrement(); }

    public synchronized void writePage(Page page) throws IOException {
        byte[] bytes  = PageSerializer.serialize(page);
        ByteBuffer buf = ByteBuffer.wrap(bytes);
        long offset   = page.getPageId() * (long) engineConfig.getPageSize();

        if (page.getPageId() >= pageCount.get()) pageCount.set(page.getPageId() + 1);

        fileChannel.position(offset);
        while (buf.hasRemaining()) fileChannel.write(buf);
        fileChannel.force(false);
    }

    public synchronized Page readPage(long pageId) throws IOException {
        if (pageId < 0 || pageId >= pageCount.get())
            throw new IOException("Invalid pageId=" + pageId + ", total=" + pageCount.get());

        int pageSize  = engineConfig.getPageSize();
        ByteBuffer buf = ByteBuffer.allocate(pageSize);
        fileChannel.position(pageId * (long) pageSize);

        int read = 0;
        while (read < pageSize) {
            int n = fileChannel.read(buf);
            if (n == -1) throw new IOException("Unexpected EOF reading page " + pageId);
            read += n;
        }
        return PageSerializer.deserialize(buf.array());
    }

    public synchronized Page readPageUnchecked(long pageId) throws IOException {
        int  pageSize = engineConfig.getPageSize();
        long offset   = pageId * (long) pageSize;

        if (offset >= fileChannel.size()) return new Page(pageId, Page.PageType.FREE);

        ByteBuffer buf = ByteBuffer.allocate(pageSize);
        fileChannel.position(offset);
        int read = 0;
        while (read < pageSize) {
            int n = fileChannel.read(buf);
            if (n == -1) break;
            read += n;
        }
        if (read < pageSize) return new Page(pageId, Page.PageType.FREE);
        return PageSerializer.deserializeUnchecked(buf.array());
    }

    public long getPageCount() { return pageCount.get(); }

    public void fsync() throws IOException {
        if (fileChannel != null && fileChannel.isOpen()) fileChannel.force(true);
    }

    // ── Test helpers ──────────────────────────────────────────────────────────
    public void setStoragePathForTest(String path) { this.storagePath = path; }
    public void initForTest() throws java.io.IOException { init(); }
}

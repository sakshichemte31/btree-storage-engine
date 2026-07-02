package com.btree.engine;

import com.btree.bloom.BloomFilter;
import com.btree.buffer.BufferPool;
import com.btree.freelist.FreePageList;
import com.btree.engine.NodeSerializer.BTreeNode;
import com.btree.wal.WalManager;
import org.springframework.stereotype.Component;

import jakarta.annotation.PostConstruct;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.locks.ReentrantReadWriteLock;
import java.util.logging.Logger;

/**
 * Disk-based B+ Tree.
 * Order and min-keys are read from EngineConfig — no hardcoded values.
 */
@Component
public class BPlusTree {

    private static final Logger log = Logger.getLogger(BPlusTree.class.getName());

    private static final long NO_PAGE       = -1L;
    private static final long META_PAGE_ID  = 0L;
    private static final long INITIAL_ROOT  = 1L;

    private final BufferPool  bufferPool;
    private final DiskManager diskManager;
    private final WalManager  walManager;
    private final EngineConfig engineConfig;

    private final BloomFilter  bloomFilter;
    private final FreePageList freePageList;

    private final ReentrantReadWriteLock treeLock = new ReentrantReadWriteLock();
    private volatile long rootPageId = INITIAL_ROOT;

    public BPlusTree(BufferPool bufferPool, DiskManager diskManager,
                     WalManager walManager, EngineConfig engineConfig,
                     BloomFilter bloomFilter, FreePageList freePageList) {
        this.bufferPool   = bufferPool;
        this.diskManager  = diskManager;
        this.walManager   = walManager;
        this.engineConfig = engineConfig;
        this.bloomFilter  = bloomFilter;
        this.freePageList = freePageList;
    }

    @PostConstruct
    public void init() throws IOException {
        if (diskManager.getPageCount() > 0) {
            try {
                Page meta = bufferPool.getPage(META_PAGE_ID);
                ByteBuffer buf = ByteBuffer.wrap(meta.getRawData(),
                    PageSerializer.OFFSET_BODY, PageSerializer.bodySize());
                long storedRoot = buf.getLong();
                if (storedRoot > 0) rootPageId = storedRoot;
                bufferPool.unpin(META_PAGE_ID, false);
            } catch (Exception e) {
                log.warning("Metadata unreadable, fresh tree: " + e.getMessage());
                initFreshTree();
            }
        } else {
            initFreshTree();
        }
        log.info("BPlusTree ready. root=" + rootPageId
            + " order=" + engineConfig.getTreeOrder()
            + " minKeys=" + engineConfig.getTreeMinKeys()
            + " pageSize=" + engineConfig.getPageSize());
    }

    private void initFreshTree() throws IOException {
        diskManager.allocatePage(); // page 0 = meta
        diskManager.allocatePage(); // page 1 = root
        Page rootPage = bufferPool.newPage(INITIAL_ROOT, Page.PageType.LEAF);
        BTreeNode root = new BTreeNode(INITIAL_ROOT, true);
        rootPage.replaceData(NodeSerializer.serialize(root));
        bufferPool.unpin(INITIAL_ROOT, true);
        saveRootId(INITIAL_ROOT);
        rootPageId = INITIAL_ROOT;
    }

    private void saveRootId(long rootId) throws IOException {
        Page meta = diskManager.getPageCount() > 0
            ? bufferPool.getPage(META_PAGE_ID)
            : bufferPool.newPage(META_PAGE_ID, Page.PageType.FREE);

        byte[] body = new byte[PageSerializer.bodySize()];
        ByteBuffer.wrap(body).putLong(rootId);
        meta.write(body, PageSerializer.OFFSET_BODY, body.length);
        bufferPool.unpin(META_PAGE_ID, true);
        this.rootPageId = rootId;
    }

    // ── Public API ────────────────────────────────────────────────────────────

    public void insert(long key, byte[] value) throws IOException {
        treeLock.writeLock().lock();
        long txnId = walManager.beginTransaction();
        try {
            byte[] padded = Arrays.copyOf(value, NodeSerializer.VALUE_SIZE);
            insertInternal(rootPageId, key, padded, NO_PAGE, txnId);
            walManager.commit(txnId);
            bloomFilter.add(key);  // update bloom after confirmed commit
        } catch (Exception e) {
            walManager.abort(txnId);
            throw e;
        } finally {
            treeLock.writeLock().unlock();
        }
    }

    public byte[] search(long key) throws IOException {
        // Bloom filter short-circuit: definitely absent → skip disk entirely
        if (!bloomFilter.mightContain(key)) return null;
        treeLock.readLock().lock();
        try { return searchInternal(rootPageId, key); }
        finally { treeLock.readLock().unlock(); }
    }

    public List<byte[]> rangeSearch(long startKey, long endKey) throws IOException {
        treeLock.readLock().lock();
        try { return rangeSearchInternal(startKey, endKey); }
        finally { treeLock.readLock().unlock(); }
    }

    public void delete(long key) throws IOException {
        treeLock.writeLock().lock();
        long txnId = walManager.beginTransaction();
        try {
            deleteInternal(rootPageId, key, NO_PAGE, -1, txnId);
            walManager.commit(txnId);
        } catch (Exception e) {
            walManager.abort(txnId);
            throw e;
        } finally {
            treeLock.writeLock().unlock();
        }
    }

    // ── Insert ────────────────────────────────────────────────────────────────

    private SplitResult insertInternal(long pageId, long key, byte[] value,
                                        long parentId, long txnId) throws IOException {
        Page page     = bufferPool.getPage(pageId);
        BTreeNode node = NodeSerializer.deserialize(page);
        bufferPool.unpin(pageId, false);

        if (node.isLeaf) return insertIntoLeaf(node, key, value, txnId);

        int childIdx      = findChildIndex(node, key);
        long childPageId  = node.childIds.get(childIdx);
        SplitResult split = insertInternal(childPageId, key, value, pageId, txnId);

        if (split == null) return null;
        return insertIntoInternal(node, split.promotedKey(), split.rightPageId(), txnId);
    }

    private SplitResult insertIntoLeaf(BTreeNode leaf, long key, byte[] value,
                                        long txnId) throws IOException {
        int pos = findInsertPosition(leaf.keys, key);
        if (pos < leaf.keys.size() && leaf.keys.get(pos) == key) {
            leaf.values.set(pos, value);
            flushNode(leaf, txnId);
            return null;
        }
        leaf.keys.add(pos, key);
        leaf.values.add(pos, value);

        int effectiveMax = Math.min(engineConfig.getTreeOrder(), NodeSerializer.maxKeysLeaf());
        if (leaf.keys.size() <= effectiveMax) {
            flushNode(leaf, txnId);
            return null;
        }
        return splitLeaf(leaf, txnId);
    }

    private SplitResult splitLeaf(BTreeNode leaf, long txnId) throws IOException {
        int mid         = leaf.keys.size() / 2;
        long newPageId  = freePageList.poll().orElseGet(diskManager::allocatePage);
        BTreeNode right = new BTreeNode(newPageId, true);
        right.parentId  = leaf.parentId;
        right.nextLeafId = leaf.nextLeafId;
        right.keys   = new ArrayList<>(leaf.keys.subList(mid, leaf.keys.size()));
        right.values = new ArrayList<>(leaf.values.subList(mid, leaf.values.size()));
        leaf.keys    = new ArrayList<>(leaf.keys.subList(0, mid));
        leaf.values  = new ArrayList<>(leaf.values.subList(0, mid));
        leaf.nextLeafId = newPageId;

        flushNode(leaf, txnId);

        int  pageSize  = engineConfig.getPageSize();
        Page rightPage = bufferPool.newPage(newPageId, Page.PageType.LEAF);
        byte[] afterR  = NodeSerializer.serialize(right);
        rightPage.replaceData(afterR);
        bufferPool.unpin(newPageId, true);
        walManager.logWrite(txnId, newPageId, new byte[pageSize], afterR);

        if (leaf.parentId == NO_PAGE) {
            createNewRoot(leaf.pageId, right.keys.get(0), newPageId, txnId);
            return null;
        }
        return new SplitResult(right.keys.get(0), newPageId);
    }

    private SplitResult insertIntoInternal(BTreeNode node, long promotedKey,
                                            long rightChildId, long txnId) throws IOException {
        int pos = findInsertPosition(node.keys, promotedKey);
        node.keys.add(pos, promotedKey);
        node.childIds.add(pos + 1, rightChildId);

        if (node.keys.size() <= Math.min(engineConfig.getTreeOrder(), NodeSerializer.maxKeysInternal())) {
            flushNode(node, txnId);
            return null;
        }
        return splitInternal(node, txnId);
    }

    private SplitResult splitInternal(BTreeNode node, long txnId) throws IOException {
        int  mid       = node.keys.size() / 2;
        long promoted  = node.keys.get(mid);
        long newPageId = freePageList.poll().orElseGet(diskManager::allocatePage);
        BTreeNode right = new BTreeNode(newPageId, false);
        right.parentId  = node.parentId;
        right.keys     = new ArrayList<>(node.keys.subList(mid + 1, node.keys.size()));
        right.childIds = new ArrayList<>(node.childIds.subList(mid + 1, node.childIds.size()));
        node.keys      = new ArrayList<>(node.keys.subList(0, mid));
        node.childIds  = new ArrayList<>(node.childIds.subList(0, mid + 1));

        flushNode(node, txnId);

        int  pageSize  = engineConfig.getPageSize();
        Page rightPage = bufferPool.newPage(newPageId, Page.PageType.INTERNAL);
        byte[] afterR  = NodeSerializer.serialize(right);
        rightPage.replaceData(afterR);
        bufferPool.unpin(newPageId, true);
        walManager.logWrite(txnId, newPageId, new byte[pageSize], afterR);

        if (node.parentId == NO_PAGE) {
            createNewRoot(node.pageId, promoted, newPageId, txnId);
            return null;
        }
        return new SplitResult(promoted, newPageId);
    }

    private void createNewRoot(long leftId, long promotedKey,
                                long rightId, long txnId) throws IOException {
        long newRootId  = freePageList.poll().orElseGet(diskManager::allocatePage);
        BTreeNode root  = new BTreeNode(newRootId, false);
        root.keys.add(promotedKey);
        root.childIds.add(leftId);
        root.childIds.add(rightId);

        int  pageSize  = engineConfig.getPageSize();
        Page rootPage  = bufferPool.newPage(newRootId, Page.PageType.INTERNAL);
        byte[] afterR  = NodeSerializer.serialize(root);
        rootPage.replaceData(afterR);
        bufferPool.unpin(newRootId, true);
        walManager.logWrite(txnId, newRootId, new byte[pageSize], afterR);
        saveRootId(newRootId);
    }

    // ── Search ────────────────────────────────────────────────────────────────

    private byte[] searchInternal(long pageId, long key) throws IOException {
        Page page     = bufferPool.getPage(pageId);
        BTreeNode node = NodeSerializer.deserialize(page);
        bufferPool.unpin(pageId, false);

        if (node.isLeaf) {
            int idx = binarySearch(node.keys, key);
            return idx >= 0 ? node.values.get(idx).clone() : null;
        }
        return searchInternal(node.childIds.get(findChildIndex(node, key)), key);
    }

    private List<byte[]> rangeSearchInternal(long startKey, long endKey) throws IOException {
        List<byte[]> result = new ArrayList<>();
        long leafPageId = findLeaf(rootPageId, startKey);

        while (leafPageId != NO_PAGE) {
            Page page     = bufferPool.getPage(leafPageId);
            BTreeNode leaf = NodeSerializer.deserialize(page);
            bufferPool.unpin(leafPageId, false);

            boolean pastEnd = false;
            for (int i = 0; i < leaf.keys.size(); i++) {
                long k = leaf.keys.get(i);
                if (k > endKey)  { pastEnd = true; break; }
                if (k >= startKey) result.add(leaf.values.get(i).clone());
            }
            if (pastEnd) break;
            leafPageId = leaf.nextLeafId;
        }
        return result;
    }

    private long findLeaf(long pageId, long key) throws IOException {
        Page page     = bufferPool.getPage(pageId);
        BTreeNode node = NodeSerializer.deserialize(page);
        bufferPool.unpin(pageId, false);
        if (node.isLeaf) return pageId;
        return findLeaf(node.childIds.get(findChildIndex(node, key)), key);
    }

    // ── Delete ────────────────────────────────────────────────────────────────

    private void deleteInternal(long pageId, long key, long parentId,
                                  int childIdx, long txnId) throws IOException {
        Page page     = bufferPool.getPage(pageId);
        BTreeNode node = NodeSerializer.deserialize(page);
        bufferPool.unpin(pageId, false);

        if (node.isLeaf) {
            int pos = binarySearch(node.keys, key);
            if (pos < 0) return;
            node.keys.remove(pos);
            node.values.remove(pos);
            flushNode(node, txnId);
            if (node.parentId != NO_PAGE && node.keys.size() < engineConfig.getTreeMinKeys())
                handleUnderflow(node, parentId, childIdx, txnId);
            return;
        }

        int idx = findChildIndex(node, key);
        deleteInternal(node.childIds.get(idx), key, pageId, idx, txnId);

        page = bufferPool.getPage(pageId);
        node = NodeSerializer.deserialize(page);
        bufferPool.unpin(pageId, false);

        if (node.parentId != NO_PAGE && node.keys.size() < engineConfig.getTreeMinKeys())
            handleUnderflow(node, parentId, childIdx, txnId);
    }

    private void handleUnderflow(BTreeNode node, long parentId,
                                   int nodeIdx, long txnId) throws IOException {
        if (parentId == NO_PAGE) return;

        Page parentPage  = bufferPool.getPage(parentId);
        BTreeNode parent = NodeSerializer.deserialize(parentPage);
        bufferPool.unpin(parentId, false);

        int minKeys = engineConfig.getTreeMinKeys();

        if (nodeIdx > 0) {
            long leftId   = parent.childIds.get(nodeIdx - 1);
            Page leftPage = bufferPool.getPage(leftId);
            BTreeNode left = NodeSerializer.deserialize(leftPage);
            bufferPool.unpin(leftId, false);
            if (left.keys.size() > minKeys) { borrowFromLeft(node, left, parent, nodeIdx, txnId); return; }
        }

        if (nodeIdx < parent.childIds.size() - 1) {
            long rightId    = parent.childIds.get(nodeIdx + 1);
            Page rightPage  = bufferPool.getPage(rightId);
            BTreeNode right = NodeSerializer.deserialize(rightPage);
            bufferPool.unpin(rightId, false);
            if (right.keys.size() > minKeys) { borrowFromRight(node, right, parent, nodeIdx, txnId); return; }
        }

        if (nodeIdx > 0) mergeNodes(parentId, nodeIdx - 1, txnId);
        else             mergeNodes(parentId, nodeIdx,     txnId);
    }

    private void borrowFromLeft(BTreeNode node, BTreeNode left, BTreeNode parent,
                                  int nodeIdx, long txnId) throws IOException {
        if (node.isLeaf) {
            node.keys.add(0, left.keys.remove(left.keys.size() - 1));
            node.values.add(0, left.values.remove(left.values.size() - 1));
            parent.keys.set(nodeIdx - 1, node.keys.get(0));
        } else {
            node.keys.add(0, parent.keys.get(nodeIdx - 1));
            node.childIds.add(0, left.childIds.remove(left.childIds.size() - 1));
            parent.keys.set(nodeIdx - 1, left.keys.remove(left.keys.size() - 1));
        }
        flushNode(left, txnId); flushNode(node, txnId); flushNode(parent, txnId);
    }

    private void borrowFromRight(BTreeNode node, BTreeNode right, BTreeNode parent,
                                   int nodeIdx, long txnId) throws IOException {
        if (node.isLeaf) {
            node.keys.add(right.keys.remove(0));
            node.values.add(right.values.remove(0));
            parent.keys.set(nodeIdx, right.keys.get(0));
        } else {
            node.keys.add(parent.keys.get(nodeIdx));
            node.childIds.add(right.childIds.remove(0));
            parent.keys.set(nodeIdx, right.keys.remove(0));
        }
        flushNode(right, txnId); flushNode(node, txnId); flushNode(parent, txnId);
    }

    private void mergeNodes(long parentId, int leftIdx, long txnId) throws IOException {
        Page parentPage  = bufferPool.getPage(parentId);
        BTreeNode parent = NodeSerializer.deserialize(parentPage);
        bufferPool.unpin(parentId, false);

        long leftId  = parent.childIds.get(leftIdx);
        long rightId = parent.childIds.get(leftIdx + 1);

        BTreeNode left  = NodeSerializer.deserialize(bufferPool.getPage(leftId));
        bufferPool.unpin(leftId, false);
        BTreeNode right = NodeSerializer.deserialize(bufferPool.getPage(rightId));
        bufferPool.unpin(rightId, false);

        if (!left.isLeaf) left.keys.add(parent.keys.get(leftIdx));
        left.keys.addAll(right.keys);

        if (left.isLeaf) { left.values.addAll(right.values); left.nextLeafId = right.nextLeafId; }
        else             { left.childIds.addAll(right.childIds); }

        parent.keys.remove(leftIdx);
        parent.childIds.remove(leftIdx + 1);

        flushNode(left, txnId); flushNode(parent, txnId);

        Page freeRight = bufferPool.getPage(rightId);
        freeRight.setPageType(Page.PageType.FREE);
        bufferPool.unpin(rightId, true);
        freePageList.free(rightId);  // return merged page to free list

        if (parent.pageId == rootPageId && parent.keys.isEmpty()) saveRootId(leftId);
    }

    // ── Helpers ───────────────────────────────────────────────────────────────

    private int binarySearch(List<Long> keys, long target) {
        int lo = 0, hi = keys.size() - 1;
        while (lo <= hi) {
            int mid = (lo + hi) >>> 1;
            long k  = keys.get(mid);
            if (k == target) return mid;
            if (k < target)  lo = mid + 1;
            else             hi = mid - 1;
        }
        return -1;
    }

    private int findInsertPosition(List<Long> keys, long key) {
        int lo = 0, hi = keys.size();
        while (lo < hi) {
            int mid = (lo + hi) >>> 1;
            if (keys.get(mid) < key) lo = mid + 1;
            else                     hi = mid;
        }
        return lo;
    }

    private int findChildIndex(BTreeNode node, long key) {
        int i = 0;
        while (i < node.keys.size() && key >= node.keys.get(i)) i++;
        return i;
    }

    private void flushNode(BTreeNode node, long txnId) throws IOException {
        Page page     = bufferPool.getPage(node.pageId);
        byte[] before = page.getData();
        byte[] after  = NodeSerializer.serialize(node);
        page.replaceData(after);
        bufferPool.unpin(node.pageId, true);
        walManager.logWrite(txnId, node.pageId, before, after);
    }

    public long getRootPageId() { return rootPageId; }

    private record SplitResult(long promotedKey, long rightPageId) {}
}

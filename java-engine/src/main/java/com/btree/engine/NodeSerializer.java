package com.btree.engine;

import java.nio.ByteBuffer;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/**
 * Encodes/decodes B+ Tree nodes to/from Page body bytes.
 * All sizes derived from Page.getPageSize() at runtime — no literals.
 *
 * Node header inside body (21 bytes):
 *   isLeaf(1) + keyCount(4) + parentId(8) + nextLeafId(8)
 */
public class NodeSerializer {

    // VALUE_SIZE is also configurable: btree.page.size / 64 gives ~64 bytes per value
    // Here we fix at a safe 64 bytes but expose it for reference
    public static final int VALUE_SIZE  = 64;
    public static final int NODE_HDR    = 1 + 4 + 8 + 8; // 21 bytes

    private NodeSerializer() {}

    // ── Live size helpers ─────────────────────────────────────────────────────

    private static int bodyOffset() { return PageSerializer.OFFSET_BODY; }
    private static int bodySize()   { return PageSerializer.bodySize(); }

    public static int maxKeysLeaf() {
        return (bodySize() - NODE_HDR) / (Long.BYTES + VALUE_SIZE);
    }

    public static int maxKeysInternal() {
        return (bodySize() - NODE_HDR - Long.BYTES) / (2 * Long.BYTES);
    }

    // ── BTreeNode ─────────────────────────────────────────────────────────────

    public static class BTreeNode {
        public long   pageId;
        public boolean isLeaf;
        public long   parentId   = -1L;
        public long   nextLeafId = -1L;
        public List<Long>   keys      = new ArrayList<>();
        public List<Long>   childIds  = new ArrayList<>();
        public List<byte[]> values    = new ArrayList<>();

        public BTreeNode(long pageId, boolean isLeaf) {
            this.pageId = pageId;
            this.isLeaf = isLeaf;
        }

        public int keyCount() { return keys.size(); }

        @Override
        public String toString() {
            return String.format("BTreeNode{page=%d, leaf=%b, keys=%d, parent=%d}",
                pageId, isLeaf, keys.size(), parentId);
        }
    }

    // ── Serialize ─────────────────────────────────────────────────────────────

    public static byte[] serialize(BTreeNode node) {
        int pageSize = Page.getPageSize();
        int bsz      = pageSize - bodyOffset();
        int keyCount = node.keys.size();

        int required = NODE_HDR + keyCount * Long.BYTES
            + (node.isLeaf ? keyCount * VALUE_SIZE : (keyCount + 1) * Long.BYTES);

        if (required > bsz)
            throw new IllegalStateException(
                "Node too large: " + required + " > " + bsz + " body bytes");

        byte[] pageBytes = new byte[pageSize];
        ByteBuffer buf   = ByteBuffer.wrap(pageBytes, bodyOffset(), bsz);

        buf.put((byte)(node.isLeaf ? 1 : 0));
        buf.putInt(keyCount);
        buf.putLong(node.parentId);
        buf.putLong(node.nextLeafId);

        for (long key : node.keys) buf.putLong(key);

        if (node.isLeaf) {
            for (byte[] val : node.values)
                buf.put(Arrays.copyOf(val, VALUE_SIZE));
        } else {
            for (long childId : node.childIds) buf.putLong(childId);
        }

        return pageBytes;
    }

    // ── Deserialize ───────────────────────────────────────────────────────────

    public static BTreeNode deserialize(Page page) {
        int pageSize = Page.getPageSize();
        int bsz      = pageSize - bodyOffset();
        byte[] raw   = page.getRawData();
        ByteBuffer buf = ByteBuffer.wrap(raw, bodyOffset(), bsz);

        boolean isLeaf   = buf.get() == 1;
        int     keyCount = buf.getInt();
        long    parentId = buf.getLong();
        long    nextLeaf = buf.getLong();

        if (keyCount < 0 || keyCount > 10000)
            throw new IllegalStateException("Corrupted keyCount=" + keyCount + " page=" + page.getPageId());

        BTreeNode node    = new BTreeNode(page.getPageId(), isLeaf);
        node.parentId     = parentId;
        node.nextLeafId   = nextLeaf;

        for (int i = 0; i < keyCount; i++) node.keys.add(buf.getLong());

        if (isLeaf) {
            for (int i = 0; i < keyCount; i++) {
                byte[] val = new byte[VALUE_SIZE];
                buf.get(val);
                node.values.add(val);
            }
        } else {
            for (int i = 0; i < keyCount + 1; i++) node.childIds.add(buf.getLong());
        }

        return node;
    }
}

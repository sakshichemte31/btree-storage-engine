package com.btree.api;

import com.btree.buffer.BufferPool;
import com.btree.engine.BPlusTree;
import com.btree.engine.NodeSerializer;
import com.btree.engine.NodeSerializer.BTreeNode;
import com.btree.engine.Page;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.io.IOException;
import java.util.*;

/**
 * GET /api/tree/visualize?maxNodes=200
 *
 * Returns the live B+ Tree structure as a JSON node graph.
 * Used by the React Tree Visualizer page.
 *
 * Response shape:
 * {
 *   "rootPageId": 1,
 *   "totalNodes": 42,
 *   "height": 3,
 *   "nodes": [
 *     { "pageId": 1, "type": "INTERNAL", "keys": [50,100], "childIds": [2,3,4], "keyCount": 2 },
 *     { "pageId": 2, "type": "LEAF",     "keys": [1,2,3],  "nextLeafId": 3,    "keyCount": 3 },
 *     ...
 *   ],
 *   "edges": [
 *     { "from": 1, "to": 2, "label": "<50" },
 *     ...
 *   ]
 * }
 */
@RestController
@RequestMapping("/api/tree")
@CrossOrigin(origins = "*")
public class TreeVisualizerController {

    private static final int DEFAULT_MAX_NODES = 200;

    private final BPlusTree   tree;
    private final BufferPool  bufferPool;

    public TreeVisualizerController(BPlusTree tree, BufferPool bufferPool) {
        this.tree       = tree;
        this.bufferPool = bufferPool;
    }

    @GetMapping("/visualize")
    public ResponseEntity<Map<String, Object>> visualize(
            @RequestParam(defaultValue = "200") int maxNodes) throws IOException {

        long rootId = tree.getRootPageId();

        List<Map<String, Object>> nodes = new ArrayList<>();
        List<Map<String, Object>> edges = new ArrayList<>();

        // BFS traversal capped at maxNodes
        Queue<Long> queue   = new LinkedList<>();
        Set<Long>   visited = new LinkedHashSet<>();
        queue.add(rootId);
        int height = 0;
        Map<Long, Integer> depthMap = new HashMap<>();
        depthMap.put(rootId, 0);

        while (!queue.isEmpty() && nodes.size() < maxNodes) {
            long pageId = queue.poll();
            if (visited.contains(pageId) || pageId < 0) continue;
            visited.add(pageId);

            int depth = depthMap.getOrDefault(pageId, 0);
            height = Math.max(height, depth);

            try {
                Page page = bufferPool.getPage(pageId);
                BTreeNode node = NodeSerializer.deserialize(page);
                bufferPool.unpin(pageId, false);

                // Build node descriptor
                Map<String, Object> n = new LinkedHashMap<>();
                n.put("pageId",      pageId);
                n.put("type",        node.isLeaf ? "LEAF" : "INTERNAL");
                n.put("keyCount",    node.keyCount());
                n.put("keys",        node.keys.size() > 20
                    ? node.keys.subList(0, 20)   // cap keys shown
                    : new ArrayList<>(node.keys));
                n.put("depth",       depth);
                n.put("parentId",    node.parentId);
                if (node.isLeaf) {
                    n.put("nextLeafId", node.nextLeafId);
                } else {
                    n.put("childIds", new ArrayList<>(node.childIds));
                }
                nodes.add(n);

                // Build edges
                if (!node.isLeaf) {
                    for (int i = 0; i < node.childIds.size(); i++) {
                        long childId = node.childIds.get(i);
                        if (childId < 0) continue;

                        String label;
                        if (i == 0)
                            label = "< " + (node.keys.isEmpty() ? "?" : node.keys.get(0));
                        else if (i >= node.keys.size())
                            label = "≥ " + node.keys.get(node.keys.size() - 1);
                        else
                            label = node.keys.get(i - 1) + " – " + node.keys.get(i);

                        edges.add(Map.of(
                            "from",  pageId,
                            "to",    childId,
                            "label", label,
                            "index", i
                        ));

                        depthMap.put(childId, depth + 1);
                        queue.add(childId);
                    }
                }

                // Leaf chain edges (sibling links)
                if (node.isLeaf && node.nextLeafId > 0) {
                    edges.add(Map.of(
                        "from",  pageId,
                        "to",    node.nextLeafId,
                        "label", "next",
                        "type",  "sibling"
                    ));
                }

            } catch (Exception e) {
                // Skip unreadable pages — don't crash the visualizer
                nodes.add(Map.of("pageId", pageId, "error", e.getMessage()));
            }
        }

        Map<String, Object> result = new LinkedHashMap<>();
        result.put("rootPageId",  rootId);
        result.put("totalNodes",  nodes.size());
        result.put("height",      height + 1);
        result.put("truncated",   !queue.isEmpty());
        result.put("maxNodes",    maxNodes);
        result.put("nodes",       nodes);
        result.put("edges",       edges);

        return ResponseEntity.ok(result);
    }

    @GetMapping("/stats")
    public ResponseEntity<Map<String, Object>> treeStats() throws IOException {
        long rootId = tree.getRootPageId();

        // Quick BFS to count leaves, internal nodes, total keys
        long leafCount = 0, internalCount = 0, totalKeys = 0;
        Queue<Long> queue   = new LinkedList<>();
        Set<Long>   visited = new HashSet<>();
        queue.add(rootId);

        while (!queue.isEmpty()) {
            long pageId = queue.poll();
            if (visited.contains(pageId) || pageId < 0) continue;
            visited.add(pageId);

            try {
                Page page = bufferPool.getPage(pageId);
                BTreeNode node = NodeSerializer.deserialize(page);
                bufferPool.unpin(pageId, false);

                totalKeys += node.keyCount();
                if (node.isLeaf) {
                    leafCount++;
                } else {
                    internalCount++;
                    for (long child : node.childIds)
                        if (child >= 0 && !visited.contains(child)) queue.add(child);
                }
            } catch (Exception ignored) {}
        }

        Map<String, Object> s = new LinkedHashMap<>();
        s.put("rootPageId",    rootId);
        s.put("leafNodes",     leafCount);
        s.put("internalNodes", internalCount);
        s.put("totalNodes",    leafCount + internalCount);
        s.put("totalKeys",     totalKeys);
        s.put("avgKeysPerLeaf", leafCount > 0
            ? String.format("%.1f", totalKeys / (double) leafCount) : "0");
        return ResponseEntity.ok(s);
    }
}

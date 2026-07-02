package com.btree.api;

import com.btree.engine.BPlusTree;
import com.btree.engine.EngineConfig;
import org.springframework.stereotype.Component;

import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * SQL-like query parser.
 * EXPLAIN returns live config values — nothing hardcoded.
 */
@Component
public class QueryParser {

    private static final Pattern CREATE = Pattern.compile(
        "CREATE\\s+TABLE\\s+(\\w+)\\s*\\((.+)\\)", Pattern.CASE_INSENSITIVE);
    private static final Pattern INSERT = Pattern.compile(
        "INSERT\\s+INTO\\s+(\\w+)\\s+VALUES\\s*\\((.+)\\)", Pattern.CASE_INSENSITIVE);
    private static final Pattern SELECT_EQ = Pattern.compile(
        "SELECT\\s+\\*\\s+FROM\\s+(\\w+)\\s+WHERE\\s+(\\w+)\\s*=\\s*(-?\\d+)", Pattern.CASE_INSENSITIVE);
    private static final Pattern SELECT_BETWEEN = Pattern.compile(
        "SELECT\\s+\\*\\s+FROM\\s+(\\w+)\\s+WHERE\\s+(\\w+)\\s+BETWEEN\\s+(-?\\d+)\\s+AND\\s+(-?\\d+)", Pattern.CASE_INSENSITIVE);
    private static final Pattern DELETE_EQ = Pattern.compile(
        "DELETE\\s+FROM\\s+(\\w+)\\s+WHERE\\s+(\\w+)\\s*=\\s*(-?\\d+)", Pattern.CASE_INSENSITIVE);
    private static final Pattern EXPLAIN = Pattern.compile(
        "EXPLAIN\\s+(SELECT.+)", Pattern.CASE_INSENSITIVE);

    private final Map<String, List<ColumnDef>> tables = new ConcurrentHashMap<>();
    private final BPlusTree    tree;
    private final EngineConfig engineConfig;

    public QueryParser(BPlusTree tree, EngineConfig engineConfig) {
        this.tree         = tree;
        this.engineConfig = engineConfig;
    }

    public record ColumnDef(String name, String type) {}
    public record QueryResult(
        boolean success, String message,
        List<Map<String, Object>> rows,
        Map<String, Object> planJson
    ) {
        public static QueryResult ok(String msg)                        { return new QueryResult(true,  msg,  List.of(), null); }
        public static QueryResult rows(List<Map<String, Object>> rows)  { return new QueryResult(true,  "OK", rows,       null); }
        public static QueryResult error(String msg)                     { return new QueryResult(false, msg,  List.of(), null); }
        public static QueryResult plan(Map<String, Object> plan)        { return new QueryResult(true,  "EXPLAIN", List.of(), plan); }
    }

    public QueryResult execute(String sql) {
        if (sql == null || sql.isBlank()) return QueryResult.error("Empty SQL");
        String trimmed = sql.trim();
        try {
            Matcher m;
            m = EXPLAIN.matcher(trimmed);      if (m.matches()) return explainSelect(m.group(1));
            m = CREATE.matcher(trimmed);       if (m.matches()) return createTable(m.group(1), m.group(2));
            m = INSERT.matcher(trimmed);       if (m.matches()) return insertInto(m.group(1), m.group(2));
            m = SELECT_EQ.matcher(trimmed);    if (m.matches()) return selectEq(m.group(1), m.group(2), Long.parseLong(m.group(3)));
            m = SELECT_BETWEEN.matcher(trimmed);
            if (m.matches()) return selectBetween(m.group(1), m.group(2), Long.parseLong(m.group(3)), Long.parseLong(m.group(4)));
            m = DELETE_EQ.matcher(trimmed);    if (m.matches()) return deleteEq(m.group(1), m.group(2), Long.parseLong(m.group(3)));
            return QueryResult.error("Unrecognized SQL: " + trimmed);
        } catch (Exception e) {
            return QueryResult.error("Execution error: " + e.getMessage());
        }
    }

    private QueryResult createTable(String name, String colsStr) {
        List<ColumnDef> cols = new ArrayList<>();
        for (String part : colsStr.split(",")) {
            String[] tokens = part.trim().split("\\s+", 2);
            if (tokens.length < 2) return QueryResult.error("Invalid column: " + part);
            cols.add(new ColumnDef(tokens[0].trim(), tokens[1].trim()));
        }
        tables.put(name.toLowerCase(), cols);
        return QueryResult.ok("Table '" + name + "' created with " + cols.size() + " columns.");
    }

    private QueryResult insertInto(String tableName, String valuesStr) throws Exception {
        List<ColumnDef> cols = tables.get(tableName.toLowerCase());
        if (cols == null) return QueryResult.error("Table '" + tableName + "' does not exist.");
        String[] vals = valuesStr.split(",");
        if (vals.length != cols.size())
            return QueryResult.error("Column count mismatch: expected " + cols.size() + ", got " + vals.length);

        long key = -1L; String keyColName = null;
        Map<String, String> rowMap = new LinkedHashMap<>();
        for (int i = 0; i < cols.size(); i++) {
            String val = vals[i].trim().replaceAll("^['\"]|['\"]$", "");
            rowMap.put(cols.get(i).name(), val);
            if (key == -1L && isNumericType(cols.get(i).type())) {
                key = Long.parseLong(val);
                keyColName = cols.get(i).name();
            }
        }
        if (key == -1L) return QueryResult.error("No numeric key column found.");
        tree.insert(key, rowToBytes(rowMap));
        return QueryResult.ok("Inserted 1 row (key=" + key + " from " + keyColName + ").");
    }

    private QueryResult selectEq(String tableName, String col, long key) throws Exception {
        List<ColumnDef> cols = tables.get(tableName.toLowerCase());
        byte[] raw = tree.search(key);
        if (raw == null) return QueryResult.rows(List.of());
        return QueryResult.rows(List.of(bytesToRow(raw, cols)));
    }

    private QueryResult selectBetween(String tableName, String col,
                                        long start, long end) throws Exception {
        List<ColumnDef> cols = tables.get(tableName.toLowerCase());
        List<byte[]> rawList = tree.rangeSearch(start, end);
        List<Map<String, Object>> rows = new ArrayList<>();
        for (byte[] raw : rawList) rows.add(bytesToRow(raw, cols));
        return QueryResult.rows(rows);
    }

    private QueryResult deleteEq(String tableName, String col, long key) throws Exception {
        tree.delete(key);
        return QueryResult.ok("Deleted key=" + key);
    }

    /**
     * EXPLAIN returns live runtime config — nothing hardcoded.
     */
    private QueryResult explainSelect(String selectSql) {
        Map<String, Object> plan = new LinkedHashMap<>();
        plan.put("operation",   "B+ Tree Index Scan");
        plan.put("index",       "PRIMARY KEY (B+ Tree)");
        plan.put("storage",     "Disk-based, page_size=" + engineConfig.getPageSize());
        plan.put("tree_order",  engineConfig.getTreeOrder());
        plan.put("tree_min_keys", engineConfig.getTreeMinKeys());
        plan.put("buffer_pool", "LRU " + engineConfig.getBufferPoolCapacity() + " pages");
        plan.put("wal",         "REDO-only, append-only binary log");
        plan.put("search_target_ms", engineConfig.getSearchTargetMs());

        if (selectSql.toUpperCase().contains("BETWEEN")) {
            plan.put("scan_type",       "Range Scan");
            plan.put("leaf_traversal",  "Sequential via nextLeafId pointers");
        } else {
            plan.put("scan_type",   "Point Lookup");
            plan.put("complexity",  "O(log_" + engineConfig.getTreeOrder() + " N)");
        }
        return QueryResult.plan(plan);
    }

    private byte[] rowToBytes(Map<String, String> row) {
        String json = row.entrySet().stream()
            .map(e -> "\"" + e.getKey() + "\":\"" + e.getValue() + "\"")
            .reduce("{", (a, b) -> a.equals("{") ? a + b : a + "," + b) + "}";
        return json.getBytes(StandardCharsets.UTF_8);
    }

    private Map<String, Object> bytesToRow(byte[] raw, List<ColumnDef> cols) {
        String trimmed = new String(raw, StandardCharsets.UTF_8).trim().replaceAll("\0", "").trim();
        Map<String, Object> row = new LinkedHashMap<>();
        row.put("_raw", trimmed);
        if (cols != null) row.put("_columns", cols.size());
        return row;
    }

    private boolean isNumericType(String type) {
        String t = type.toUpperCase();
        return t.equals("INT") || t.equals("INTEGER") || t.equals("BIGINT") || t.equals("LONG") || t.startsWith("INT");
    }

    public Map<String, List<ColumnDef>> getTables() { return Collections.unmodifiableMap(tables); }
}

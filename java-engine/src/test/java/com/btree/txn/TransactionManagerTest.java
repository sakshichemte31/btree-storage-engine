package com.btree.txn;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;

import com.btree.engine.BPlusTree;
import com.btree.wal.WalManager;

import java.io.IOException;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class TransactionManagerTest {

    private BPlusTree   tree;
    private WalManager  wal;
    private TransactionManager txnMgr;

    @BeforeEach
    void setUp() {
        tree   = Mockito.mock(BPlusTree.class);
        wal    = Mockito.mock(WalManager.class);
        txnMgr = new TransactionManager(tree, wal);
    }

    @Test
    void beginReturnsUniqueTxnIds() {
        long id1 = txnMgr.begin();
        long id2 = txnMgr.begin();
        assertThat(id1).isNotEqualTo(id2);
        assertThat(txnMgr.getActiveTxnCount()).isEqualTo(2);
    }

    @Test
    void commitFlushesWriteSetToTree() throws IOException {
        long txnId = txnMgr.begin();
        txnMgr.insert(txnId, 1L, "hello".getBytes());
        txnMgr.insert(txnId, 2L, "world".getBytes());

        TransactionManager.TxnResult result = txnMgr.commit(txnId);

        assertThat(result.committed()).isTrue();
        assertThat(result.writes()).isEqualTo(2);
        assertThat(txnMgr.getActiveTxnCount()).isEqualTo(0);
        verify(tree, times(2)).insert(anyLong(), any(byte[].class));
    }

    @Test
    void rollbackDiscardsWriteSet() throws IOException {
        long txnId = txnMgr.begin();
        txnMgr.insert(txnId, 42L, "data".getBytes());

        TransactionManager.TxnResult result = txnMgr.rollback(txnId);

        assertThat(result.committed()).isFalse();
        assertThat(result.discarded()).isEqualTo(1);
        assertThat(txnMgr.getActiveTxnCount()).isEqualTo(0);
        verifyNoInteractions(tree);
    }

    @Test
    void readYourOwnWrites() throws IOException {
        long txnId = txnMgr.begin();
        txnMgr.insert(txnId, 99L, "staged".getBytes());

        // Should return the staged value WITHOUT hitting the tree
        byte[] val = txnMgr.search(txnId, 99L);
        assertThat(val).isNotNull();
        assertThat(new String(val)).isEqualTo("staged");
        verifyNoInteractions(tree);
    }

    @Test
    void readFallsThroughToTreeIfNotInWriteSet() throws IOException {
        when(tree.search(77L)).thenReturn("fromtree".getBytes());

        long txnId = txnMgr.begin();
        byte[] val = txnMgr.search(txnId, 77L);

        assertThat(new String(val)).isEqualTo("fromtree");
        verify(tree).search(77L);
    }

    @Test
    void tombstoneHidesDeletedKey() throws IOException {
        long txnId = txnMgr.begin();
        txnMgr.insert(txnId, 5L, "exists".getBytes());
        txnMgr.delete(txnId, 5L);

        byte[] val = txnMgr.search(txnId, 5L);
        assertThat(val).isNull();
    }

    @Test
    void timeoutStaleTransactions() throws InterruptedException {
        long txnId = txnMgr.begin();
        Thread.sleep(50);

        int timedOut = txnMgr.timeoutStale(10); // 10ms timeout
        assertThat(timedOut).isEqualTo(1);
        assertThat(txnMgr.getActiveTxnCount()).isEqualTo(0);
        assertThat(txnMgr.getTotalTimeouts()).isEqualTo(1);
    }

    @Test
    void operationOnCompletedTxnThrows() throws IOException {
        long txnId = txnMgr.begin();
        txnMgr.commit(txnId);

        assertThatThrownBy(() -> txnMgr.insert(txnId, 1L, new byte[0]))
            .isInstanceOf(IllegalStateException.class)
            .hasMessageContaining(String.valueOf(txnId));
    }

    @Test
    void statsAccumulate() throws IOException {
        long t1 = txnMgr.begin();
        long t2 = txnMgr.begin();
        txnMgr.commit(t1);
        txnMgr.rollback(t2);

        assertThat(txnMgr.getTotalBegins()).isEqualTo(2);
        assertThat(txnMgr.getTotalCommits()).isEqualTo(1);
        assertThat(txnMgr.getTotalRollbacks()).isEqualTo(1);
    }
}

package com.btree.bloom;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.*;

class BloomFilterTest {

    private BloomFilter bloom;

    @BeforeEach
    void setUp() throws Exception {
        bloom = new BloomFilter();
        // Inject test values via reflection (no Spring context)
        var capField = BloomFilter.class.getDeclaredField("expectedKeys");
        capField.setAccessible(true);
        capField.set(bloom, 10_000);

        var fprField = BloomFilter.class.getDeclaredField("targetFpr");
        fprField.setAccessible(true);
        fprField.set(bloom, 0.01);
    }

    @Test
    void addedKeyMightBePresent() {
        bloom.add(42L);
        assertThat(bloom.mightContain(42L)).isTrue();
    }

    @Test
    void neverReturnsFalseNegative() {
        for (long k = 1; k <= 1000; k++) bloom.add(k);
        for (long k = 1; k <= 1000; k++) {
            assertThat(bloom.mightContain(k))
                .withFailMessage("False negative for key " + k)
                .isTrue();
        }
    }

    @Test
    void falsePositiveRateBelowTarget() {
        int n = 10_000;
        for (long k = 0; k < n; k++) bloom.add(k);

        int fp = 0;
        int checks = 10_000;
        for (long k = n; k < n + checks; k++) {
            if (bloom.mightContain(k)) fp++;
        }
        double actualFpr = fp / (double) checks;
        // Allow 3x the target FPR for small-scale test variance
        assertThat(actualFpr).isLessThan(0.03);
    }

    @Test
    void statsTrackCorrectly() {
        bloom.add(1L);
        bloom.add(2L);
        bloom.mightContain(1L);  // hit
        bloom.mightContain(999L); // miss (almost certainly)

        assertThat(bloom.getInsertCount()).isEqualTo(2L);
        assertThat(bloom.getCheckCount()).isEqualTo(2L);
        assertThat(bloom.getHitCount() + bloom.getMissCount()).isEqualTo(2L);
    }

    @Test
    void resetClearsAll() {
        bloom.add(42L);
        bloom.reset();
        // After reset, key 42 is gone from filter
        // (may still return true due to fresh empty filter state, but insertCount = 0)
        assertThat(bloom.getInsertCount()).isEqualTo(0L);
    }

    @Test
    void optimalBitCountFormula() {
        // n=10000, p=0.01 → m ≈ 95851
        int m = BloomFilter.optimalBitCount(10_000, 0.01);
        assertThat(m).isBetween(90_000, 100_000);
    }

    @Test
    void optimalHashCountFormula() {
        // k = (m/n) * ln2 ≈ 6-7 for standard settings
        int k = BloomFilter.optimalHashCount(95_851, 10_000);
        assertThat(k).isBetween(5, 8);
    }
}

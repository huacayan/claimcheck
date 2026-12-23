package com.claimcheck.analyze;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** 数量规格（精确 / 约数 / 区间 / 下界 / 上界）与冲突判定的表驱动测试 */
class NumSpecTest {

    @Test
    void exact() {
        NumSpec s = NumSpec.parse("607");
        assertNotNull(s);
        assertEquals(607, s.lo);
        assertEquals(607, s.hi);
        assertTrue(s.matches(607));
        assertFalse(s.matches(608));
    }

    @Test
    void approxHas20PercentTolerance() {
        NumSpec s = NumSpec.parse("约 20");
        assertNotNull(s);
        assertTrue(s.matches(16) && s.matches(20) && s.matches(24));
        assertFalse(s.matches(15));
        assertFalse(s.matches(25));
    }

    @Test
    void rangeMatchesAnyInside() {
        NumSpec s = NumSpec.parse("5~6");
        assertNotNull(s);
        assertTrue(s.matches(5));
        assertTrue(s.matches(6));
        assertFalse(s.matches(4));
        assertFalse(s.matches(7));
    }

    @Test
    void lowerAndUpperBounds() {
        NumSpec ge = NumSpec.parse("≥ 20");
        assertNotNull(ge);
        assertFalse(ge.matches(19));
        assertTrue(ge.matches(20));
        assertTrue(ge.matches(9999));

        NumSpec le = NumSpec.parse("≤ 20");
        assertNotNull(le);
        assertTrue(le.matches(0));
        assertTrue(le.matches(20));
        assertFalse(le.matches(21));
    }

    @Test
    void jarCountWithSizeOnlyComparesCount() {
        NumSpec s = NumSpec.parse("607 / 23MB");
        assertNotNull(s);
        assertTrue(s.matches(607));
        assertFalse(s.matches(68));
    }

    @Test
    void unparseableReturnsNull() {
        assertNull(NumSpec.parse("abc"));
        assertNull(NumSpec.parse(""));
        assertNull(NumSpec.parse(null));
    }

    @Test
    void conflictsOnlyWhenRangesDisjoint() {
        assertTrue(NumSpec.parse("41").conflictsWith(NumSpec.parse("3")));
        assertFalse(NumSpec.parse("5~6").conflictsWith(NumSpec.parse("6")));
        assertFalse(NumSpec.parse("≥ 10").conflictsWith(NumSpec.parse("20")));
        assertTrue(NumSpec.parse("≤ 5").conflictsWith(NumSpec.parse("8")));
    }
}

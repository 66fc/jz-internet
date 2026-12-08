package com.jzteam.ledger.db;

import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotEquals;
import static org.junit.Assert.assertTrue;

public class LedgerDbScopeTest {

    @Test
    public void sameUsernameAlwaysGetsSameScope() {
        assertEquals(LedgerDbScope.keyFor("Alice"), LedgerDbScope.keyFor(" alice "));
        assertEquals(LedgerDbScope.keyFor("张三"), LedgerDbScope.keyFor("张三"));
    }

    @Test
    public void differentUsernamesGetDifferentScopes() {
        assertNotEquals(LedgerDbScope.keyFor("alice"), LedgerDbScope.keyFor("bob"));
        assertFalse(LedgerDbScope.keyFor("alice").isEmpty());
    }

    @Test
    public void emptyUsernameHasNoScope() {
        assertEquals("", LedgerDbScope.keyFor(null));
        assertEquals("", LedgerDbScope.keyFor("   "));
    }

    @Test
    public void fileHashIsStableAndBounded() {
        String scope = LedgerDbScope.keyFor("alice");
        assertEquals(LedgerDbScope.shortHash(scope), LedgerDbScope.shortHash(scope));
        assertEquals(16, LedgerDbScope.shortHash(scope).length());
        assertTrue(LedgerDbScope.shortHash(scope).matches("[0-9a-f]+"));
    }
}

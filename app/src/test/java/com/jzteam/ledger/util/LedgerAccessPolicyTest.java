package com.jzteam.ledger.util;

import org.junit.Test;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public class LedgerAccessPolicyTest {

    @Test
    public void noOwner_allowsLocalUse() {
        assertTrue(LedgerAccessPolicy.canAccess(0L, "", 0L, ""));
    }

    @Test
    public void sameCloudAccount_allows() {
        assertTrue(LedgerAccessPolicy.canAccess(7L, "alice", 7L, "alice"));
    }

    @Test
    public void differentCloudAccount_blocks() {
        assertFalse(LedgerAccessPolicy.canAccess(7L, "alice", 8L, "bob"));
    }

    @Test
    public void offlineLoginWithOwnerName_allows() {
        assertTrue(LedgerAccessPolicy.canAccess(7L, "alice", 0L, "Alice"));
    }

    @Test
    public void offlineLoginWithOtherName_blocks() {
        assertFalse(LedgerAccessPolicy.canAccess(7L, "alice", 0L, "bob"));
    }

    @Test
    public void offlineLoginWithoutStoredOwnerName_blocks() {
        assertFalse(LedgerAccessPolicy.canAccess(7L, "", 0L, "alice"));
    }
}

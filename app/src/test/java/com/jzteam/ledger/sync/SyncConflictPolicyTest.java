package com.jzteam.ledger.sync;

import org.junit.Test;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public class SyncConflictPolicyTest {

    @Test
    public void conflictAccepted_whenLocalEditPredatesSync() {
        assertTrue(SyncConflictPolicy.shouldApplyRemote(
                true, 1000L, 2000L, true, 1500L));
    }

    @Test
    public void conflictRejected_whenLocalEditHappenedDuringSync() {
        assertFalse(SyncConflictPolicy.shouldApplyRemote(
                true, 2000L, 1800L, true, 1500L));
    }

    @Test
    public void conflictRejected_atExactSyncStartToAvoidLosingEdit() {
        assertFalse(SyncConflictPolicy.shouldApplyRemote(
                true, 1500L, 1400L, true, 1500L));
    }

    @Test
    public void normalPullDoesNotOverwriteDirtyLocalRow() {
        assertFalse(SyncConflictPolicy.shouldApplyRemote(
                true, 1000L, 2000L, false, 1500L));
    }

    @Test
    public void normalPullAppliesNewerRemoteWhenLocalIsClean() {
        assertTrue(SyncConflictPolicy.shouldApplyRemote(
                false, 1000L, 2000L, false, 1500L));
    }

    @Test
    public void conflictDeleteRejected_whenLocalEditHappenedDuringSync() {
        assertFalse(SyncConflictPolicy.shouldApplyRemoteDelete(
                true, 2000L, 1800L, true, 1500L));
    }

    @Test
    public void conflictDeleteAccepted_whenLocalEditPredatesSync() {
        assertTrue(SyncConflictPolicy.shouldApplyRemoteDelete(
                true, 1000L, 2000L, true, 1500L));
    }

    @Test
    public void normalDeleteStillAppliesWhenRemoteTombstoneIsNewer() {
        assertTrue(SyncConflictPolicy.shouldApplyRemoteDelete(
                true, 1000L, 2000L, false, 1500L));
    }
}

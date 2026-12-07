package com.jzteam.ledger.update;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

/** 自动更新提示的版本去重规则。 */
public class UpdatePromptTest {

    @Test
    public void autoPromptOncePerVersion() {
        assertTrue(UpdatePrompt.shouldShow(false, false, 17, 16, 0));
        assertFalse("同一版已经提示过，自动检查不再弹",
                UpdatePrompt.shouldShow(false, false, 17, 16, 17));
        assertTrue("手动检查不受限制",
                UpdatePrompt.shouldShow(true, false, 17, 16, 17));
        assertTrue("强制更新不受限制",
                UpdatePrompt.shouldShow(false, true, 17, 16, 17));
        assertTrue("新版本重新提示",
                UpdatePrompt.shouldShow(false, false, 18, 16, 17));
    }

    @Test
    public void upToDateDoesNotPrompt() {
        assertFalse(UpdatePrompt.shouldShow(false, false, 17, 17, 0));
        assertFalse(UpdatePrompt.shouldShow(true, false, 17, 18, 0));
    }
}

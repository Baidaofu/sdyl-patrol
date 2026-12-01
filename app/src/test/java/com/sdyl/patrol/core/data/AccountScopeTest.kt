package com.sdyl.patrol.core.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 账号隔离（用户反馈：A 领的任务，切到 B 再切回 A 还在「我的」里）。
 *
 * 根因是「我领过的任务」和「离线时间账本」存成了**全局** SharedPreferences 键，
 * 换账号不会隔离；而「清除缓存」只清 Room 业务表，清不到这两份数据。
 *
 * 这里钉住隔离键的规则：同一个基础键，不同账号必须得到不同的实际键。
 */
class AccountScopeTest {

    @Test
    fun `different accounts never share a key`() {
        val a = scopedKey("my_claimed_tasks", "staff_100")
        val b = scopedKey("my_claimed_tasks", "staff_200")
        assertNotEquals(a, b)
        assertTrue(a.startsWith("my_claimed_tasks|"))
        assertTrue(b.startsWith("my_claimed_tasks|"))
    }

    @Test
    fun `same account is stable`() {
        assertEquals(
            scopedKey("my_claimed_tasks", "staff_100"),
            scopedKey("my_claimed_tasks", "staff_100"),
        )
    }

    /** 账号还没解析出来（staffId=0、未登录）时也不能退回全局键，否则又会串号 */
    @Test
    fun `blank account falls back to anonymous instead of the global key`() {
        val blank = scopedKey("my_claimed_tasks", "")
        assertEquals("my_claimed_tasks|anonymous", blank)
        assertNotEquals("my_claimed_tasks", blank)
    }

    @Test
    fun `offline ledger is scoped too`() {
        val a = scopedKey("offline_task_times", "staff_100")
        val b = scopedKey("offline_task_times", "staff_200")
        assertNotEquals(a, b)
        assertFalse(a == "offline_task_times")
    }
}

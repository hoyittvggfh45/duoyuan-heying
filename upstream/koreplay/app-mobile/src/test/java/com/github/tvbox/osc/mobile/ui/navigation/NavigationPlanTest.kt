package com.github.tvbox.osc.mobile.ui.navigation

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class NavigationPlanTest {

    private val six = listOf("home", "ext:recommend", "channel", "shortdrama", "ext:calc", "settings")

    @Test fun everythingThatFitsIsShownDirectlyWithoutMore() {
        // 之前的问题：6 个入口、7 格空间，却显示 5 个 + 「更多」（里面只有设置）
        val plan = planNavigation(six, emptySet(), slots = 7)
        assertEquals(six, plan.direct)
        assertFalse(plan.hasMore)
        // 正好放得下也一样
        assertFalse(planNavigation(six, emptySet(), slots = 6).hasMore)
    }

    @Test fun moreAppearsOnlyWhenItSavesRoomAndAlwaysHoldsAtLeastTwo() {
        val plan = planNavigation(six, emptySet(), slots = 5)
        // 4 个直接显示 + 「更多」= 5 格
        assertEquals(six.take(4), plan.direct)
        assertEquals(six.drop(4), plan.overflow)
        assertTrue(plan.overflow.size >= 2)
        for (slots in 2..6) {
            val p = planNavigation(six, emptySet(), slots)
            val buttons = p.direct.size + if (p.hasMore) 1 else 0
            assertTrue("slots=$slots 时按钮数不能超出", buttons <= slots)
            if (p.hasMore) assertTrue("「更多」至少两个入口", p.overflow.size >= 2)
        }
    }

    @Test fun pinnedItemsAlwaysGoToMoreEvenWhenThereIsRoom() {
        val plan = planNavigation(six, setOf("settings"), slots = 7)
        assertEquals(six - "settings", plan.direct)
        assertEquals(listOf("settings"), plan.overflow)
        // 空间紧时，被挤掉的排在手动收进去的前面，保持原顺序
        val tight = planNavigation(six, setOf("settings"), slots = 4)
        assertEquals(listOf("home", "ext:recommend", "channel"), tight.direct)
        assertEquals(listOf("shortdrama", "ext:calc", "settings"), tight.overflow)
    }

    @Test fun bottomTabAnchorsBeforeSettingsAfterOptionalLibrary() {
        // 底栏无「我的」项，设置就是末位：…网页→历史/收藏可选区→演员库→设置最后。
        // 旧 key 列表不含演员库时它会被追加到最后，锚定后回到设置正前方。
        val keys = listOf(
            "home", "channel", "shortDrama", "ext:novel.main", "vpmExtensions",
            "ext:webpages.tab", "history", "favorites", "settings",
            "vpmBottom:com.fanren.actress",
        )
        assertEquals(
            listOf(
                "home", "channel", "shortDrama", "ext:novel.main", "vpmExtensions",
                "ext:webpages.tab", "history", "favorites",
                "vpmBottom:com.fanren.actress", "settings",
            ),
            anchorBottomTabKeys(keys),
        )
        // 可选区未启用时演员库仍紧贴设置之前、设置最后
        assertEquals(
            listOf("home", "vpmBottom:com.fanren.actress", "settings"),
            anchorBottomTabKeys(listOf("home", "settings", "vpmBottom:com.fanren.actress")),
        )
        // 多个 bottomTab 保持组内顺序（演员库组内最后、紧贴设置，由 MobileRoot 排序）
        assertEquals(
            listOf(
                "home", "history", "vpmBottom:other", "vpmBottom:com.fanren.actress",
                "settings",
            ),
            anchorBottomTabKeys(
                listOf(
                    "home", "history", "settings",
                    "vpmBottom:other", "vpmBottom:com.fanren.actress",
                )
            ),
        )
        // 无 bottomTab 时不乱序；无设置时兜底落末尾（可选区之后）
        assertEquals(six, anchorBottomTabKeys(six))
        assertEquals(
            listOf("home", "history", "vpmBottom:com.fanren.actress"),
            anchorBottomTabKeys(listOf("home", "vpmBottom:com.fanren.actress", "history")),
        )
    }

    @Test fun tinyBarsStillKeepOneDirectEntry() {
        val plan = planNavigation(six, emptySet(), slots = 1)
        assertEquals(listOf("home"), plan.direct)
        assertTrue(plan.hasMore)
        assertEquals(emptyList<String>(), planNavigation(emptyList(), emptySet(), 5).direct)
    }
}

package com.anchornotes.app

import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/** 离线模型的四种解码配置：只验配置本身，不建引擎。 */
@RunWith(AndroidJUnit4::class)
class ModelCatalogTest {

    @Test
    fun offlineModelHasFourDistinctPaths() {
        for (model in ModelCatalog.offline) {
            val paths = ModelCatalog.fourPaths(model)
            assertEquals(model.label + " 要有四路", 4, paths.size)
            assertEquals("第一路是贪心解码，文本框灰色的原文显示的就是它", "greedy_search", paths[0].decodingMethod)
            for (path in paths) {
                assertEquals(model.assetDir, path.assetDir)
                assertTrue(
                    "在线转导只支持这两种解码方式：" + path.decodingMethod,
                    path.decodingMethod == "greedy_search" || path.decodingMethod == "modified_beam_search",
                )
            }
            val configs = paths.map { it.decodingMethod + "/" + it.maxActivePaths + "/" + it.blankPenalty }.toSet()
            assertEquals("四路的配置要各不相同", 4, configs.size)
        }
    }

    @Test
    fun onlyOneOfflineModelIsPackaged() {
        assertEquals("这一版只打包中文小模型", 1, ModelCatalog.offline.size)
        assertEquals(ModelCatalog.chinese, ModelCatalog.offline[0])
    }
}

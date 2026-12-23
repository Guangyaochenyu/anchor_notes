package com.anchornotes.app

import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/** 模型解释自己怎么处理的那些句子，不该留在笔记里。 */
@RunWith(AndroidJUnit4::class)
class NoteTidyTest {

    @Test
    fun 解释自己怎么处理的句子被去掉() {
        val md = "- 画面中出现了 XX 这一标记，具体对应元器件或参数含义，现有材料无法确认，保留原始标记，\n" +
            "- 老师讲 PN 结的导通过程"
        val out = NoteTidy.strip(md)
        assertFalse(out, out.contains("保留原始标记"))
        assertTrue(out, out.contains("PN 结"))
    }

    @Test
    fun 空壳条目被去掉() {
        val md = "- 老师讲 PN 结\n-\n* \n- 结的导通靠少子扩散"
        val out = NoteTidy.strip(md)
        assertFalse("空壳条目不该留着：" + out, out.trim().lines().any { it.trim() == "-" || it.trim() == "*" })
        assertTrue(out, out.contains("PN 结"))
        assertTrue(out, out.contains("少子扩散"))
    }

    @Test
    fun 真内容留着() {
        val md = "- 芯片标注的型号是 RV1106"
        assertTrue(NoteTidy.strip(md).contains("RV1106"))
    }
}
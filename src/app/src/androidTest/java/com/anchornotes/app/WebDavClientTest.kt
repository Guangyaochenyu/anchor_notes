package com.anchornotes.app

import android.util.Base64
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * WebDAV 网络层：回应的解析、认证的拼法。
 */
@RunWith(AndroidJUnit4::class)
class WebDavClientTest {

    /** PROPFIND 回应样例：两个回应，一个是文件，一个是目录。 */
    private val sampleXml = """<?xml version="1.0" encoding="utf-8"?>
<d:multistatus xmlns:d="DAV:">
  <d:response>
    <d:href>/dav/锚点笔记/课甲.md</d:href>
    <d:propstat><d:prop>
      <d:getlastmodified>Wed, 25 Dec 2026 10:00:00 GMT</d:getlastmodified>
      <d:getcontentlength>123</d:getcontentlength>
    </d:prop></d:propstat>
  </d:response>
  <d:response>
    <d:href>/dav/锚点笔记/</d:href>
    <d:propstat><d:prop>
      <d:getlastmodified>Wed, 25 Dec 2026 10:00:00 GMT</d:getlastmodified>
    </d:prop></d:propstat>
  </d:response>
</d:multistatus>"""

    /** PROPFIND 回应：文件路径、修改时间、大小都认得出来。 */
    @Test
    fun 解析列目录的回应() {
        val files = WebDavClient.parseList(sampleXml)
        assertEquals("文件数不对", 1, files.size)
        assertEquals("路径不对", "dav/锚点笔记/课甲.md", files[0].path)
        assertEquals("大小不对", 123L, files[0].size)
        assertTrue("时间没认出来", files[0].modifiedAt > 0L)
    }

    /** 目录本身不算文件。 */
    @Test
    fun 目录不算文件() {
        val files = WebDavClient.parseList(sampleXml)
        assertTrue("把目录算进去了", files.none { it.path.endsWith("/") })
    }

    /** 回应对不上就当没有，不崩。 */
    @Test
    fun 对不上的回应不崩() {
        assertTrue("不该有文件", WebDavClient.parseList("这不是 XML").isEmpty())
        assertTrue("不该有文件", WebDavClient.parseList("").isEmpty())
    }

    /** Basic 认证：账号密码拼一起，Base64 编码。 */
    @Test
    fun 认证头拼得对() {
        val auth = WebDavClient.basicAuth("me", "pw")
        assertTrue("前缀不对：" + auth, auth.startsWith("Basic "))
        val raw = Base64.decode(auth.substring(6), Base64.NO_WRAP).toString(Charsets.UTF_8)
        assertEquals("内容不对", "me:pw", raw)
    }

    /** 地址里的百分号编码解回来，前面的斜杠也去掉。 */
    @Test
    fun 地址解得对() {
        assertEquals("不对", "dav/课程 甲.md", WebDavClient.decodePath("/dav/%E8%AF%BE%E7%A8%8B%20%E7%94%B2.md"))
    }

    /** HTTP 的日期认得出来。 */
    @Test
    fun 日期认得出来() {
        val ms = WebDavClient.parseTime("Wed, 25 Dec 2026 10:00:00 GMT")
        assertTrue("没认出来", ms > 0L)
        assertEquals("空日期不该有值", 0L, WebDavClient.parseTime(""))
    }
}

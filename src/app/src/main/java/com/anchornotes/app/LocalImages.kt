package com.anchornotes.app

import java.net.URLDecoder

/**
 * 应用内部的图片地址。
 *
 * 笔记里写的是本机图片服务器的地址（http://127.0.0.1:8765/img/x.png），
 * 那个地址在浏览器里能直接打开。网页里显示的时候换成内部地址：
 * 内部地址走 https，由应用直接从本地文件里取，不碰网络，
 * 也就不会被系统「明文流量」之类的策略拦成一块破图。
 */
object LocalImages {

    /** 内部地址用的假域名：只在应用内部用，永远不会真的走网络。 */
    const val HOST = "local.anchor"

    /** 内部地址的根。 */
    const val BASE = "https://local.anchor"

    /**
     * 从地址里取出图片文件名。取不出来返回空。
     *
     * 只认本机的三个地址：图片服务器（IP 或 localhost）和内部地址。
     */
    fun fileName(url: String): String? {
        val index = url.indexOf("/img/")
        if (index < 0) return null
        val head = url.substring(0, index)
        val loopback = head.contains("127.0.0.1") ||
            head.contains("localhost") ||
            head.contains(HOST)
        if (!loopback) return null
        val name = url.substring(index + 5).substringBefore("?").substringBefore("#")
        if (name.isEmpty()) return null
        // 不让地址里的路径穿出去
        if (name.contains("..") || name.contains("/") || name.contains("\\")) return null
        return name
    }

    /** 把图片服务器地址换成内部地址。别的地址原样返回。 */
    fun internal(url: String): String {
        val name = fileName(url) ?: return url
        return BASE + "/img/" + name
    }

    /** 文件名可能带着转义，还原一下。 */
    fun decode(name: String): String = try {
        URLDecoder.decode(name, "UTF-8")
    } catch (e: Throwable) {
        name
    }
}

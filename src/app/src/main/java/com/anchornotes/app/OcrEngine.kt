package com.anchornotes.app

import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import android.content.Context
import android.content.res.AssetManager
import android.graphics.Bitmap
import android.graphics.Canvas
import android.os.SystemClock
import android.util.Log
import java.nio.FloatBuffer

/**
 * 离线 OCR：PP-OCRv5 mobile（检测 + 识别）跑在 ONNX Runtime 上。
 *
 * 两步：
 * 1. 检测（DBNet）：把图缩到长边 [DET_LONG_SIDE]，出一张每个像素属于文字的概率图；
 *    二值化之后按连通域找出文本行框，再按原图比例裁下来。
 * 2. 识别（CRNN + CTC）：每个文本行框缩到高 [REC_HEIGHT] 送进识别模型，
 *    输出的是每个时间步在字符表上的概率，CTC 解码成文字。
 *
 * 模型在 assets 里（[MODEL_DIR]），第一次用的时候才加载：加载要读 21 MB 并建会话，
 * 放在启动路径上会拖慢开屏。
 */
class OcrEngine(private val assets: AssetManager) {

    /** 识别出来的一行字。 */
    data class Line(
        val text: String,
        /** 这一行的可信度：0..1。 */
        val confidence: Float,
        /** 这一行在原图里的位置。 */
        val left: Int,
        val top: Int,
        val right: Int,
        val bottom: Int,
        /** 这一行是不是被笔批注过的（板书）。 */
        val board: Boolean = false,
    )

    /** 一次识别的结果。 */
    class OcrResult(
        /** 认出来的文字，按阅读顺序排好。 */
        val lines: List<Line>,
        /** 大块批注（圈画、划线）的位置。 */
        val strokes: List<BoardDetector.Stroke>,
        /** 抓的是多大的画面。 */
        val frameWidth: Int,
        val frameHeight: Int,
    )

    private val env = OrtEnvironment.getEnvironment()

    private var detSession: OrtSession? = null
    private var recSession: OrtSession? = null

    /** 字符表：第 0 个是 CTC 的空白，后面跟字典，最后一个是空格。 */
    private var characters: List<String> = emptyList()

    @Volatile
    private var loading = false

    /** 加载失败过就不再试了：模型缺失或格式不对，重试也没用。 */
    @Volatile
    private var broken = false

    /** 模型准备好了没有。 */
    fun ready(): Boolean = detSession != null && recSession != null

    /**
     * 需要的时候加载模型。已经加载过直接返回；正在加载就返回 false（等下一轮）。
     */
    fun ensureLoaded(): Boolean {
        if (broken) return false
        if (ready()) return true
        if (loading) return false
        loading = true
        try {
            loadModels()
            loading = false
            return true
        } catch (t: Throwable) {
            loading = false
            broken = true
            Log.w(TAG, "OCR 模型加载失败：" + t.message)
            return false
        }
    }

    private fun loadModels() {
        val options = OrtSession.SessionOptions()
        options.setIntraOpNumThreads(4)
        val det = env.createSession(readModel(DET_MODEL), options)
        val rec = env.createSession(readModel(REC_MODEL), options)
        detSession = det
        recSession = rec
        val lines = ArrayList<String>()
        assets.open(DICT_FILE).bufferedReader(Charsets.UTF_8).forEachLine { line ->
            lines.add(line.trimEnd('\r', '\n'))
        }
        // 第 0 位留给 CTC 的空白，最后一位是空格
        val table = ArrayList<String>(lines.size + 2)
        table.add(BLANK)
        table.addAll(lines)
        table.add(" ")
        characters = table
        Log.i(TAG, "OCR 模型就绪：字符 " + characters.size + " 个")
    }

    private fun readModel(name: String): ByteArray =
        assets.open("$MODEL_DIR/$name").use { input ->
            val buffer = ByteArray(input.available())
            var read = 0
            while (read < buffer.size) {
                val n = input.read(buffer, read, buffer.size - read)
                if (n < 0) break
                read += n
            }
            buffer
        }

    /**
     * 认一张图：返回按从上到下、从左到右排好的一行行文字。
     */
    fun recognize(bitmap: Bitmap): OcrResult {
        if (!ensureLoaded()) return emptyResult(bitmap)
        val det = detSession ?: return emptyResult(bitmap)
        val rec = recSession ?: return emptyResult(bitmap)
        return try {
            val t0 = SystemClock.uptimeMillis()
            val boxes = detect(det, bitmap)
            val t1 = SystemClock.uptimeMillis()
            // 顺带找一下画面里的批注：哪些字是老师用笔写过的
            val analysis = BoardDetector.analyze(bitmap)
            val t2 = SystemClock.uptimeMillis()
            if (boxes.isEmpty()) {
                return OcrResult(emptyList(), analysis.strokes, bitmap.width, bitmap.height)
            }
            val lines = recognizeBoxes(rec, bitmap, boxes, analysis)
            val t3 = SystemClock.uptimeMillis()
            Log.i(
                TAG,
                "OCR 分段：检测 " + boxes.size + " 框 " + (t1 - t0) + " ms，板书 " +
                    analysis.strokes.size + " 处 " + (t2 - t1) + " ms，识别 " +
                    lines.size + " 行 " + (t3 - t2) + " ms"
            )
            OcrResult(lines, analysis.strokes, bitmap.width, bitmap.height)
        } catch (t: Throwable) {
            Log.w(TAG, "OCR 出错：" + t.message)
            emptyResult(bitmap)
        }
    }

    private fun emptyResult(bitmap: Bitmap): OcrResult =
        OcrResult(emptyList(), emptyList(), bitmap.width, bitmap.height)

    /**
     * 检测：出一张概率图，按连通域找出文本行框（坐标换算回原图）。
     */
    private fun detect(session: OrtSession, bitmap: Bitmap): List<TextBox> {
        val scale = DET_LONG_SIDE.toFloat() / maxOf(bitmap.width, bitmap.height)
        val ratio = if (scale < 1f) scale else 1f
        val scaledH = Math.round(bitmap.height * ratio / 32f) * 32
        val scaledW = Math.round(bitmap.width * ratio / 32f) * 32
        val data = FloatArray(3 * scaledH * scaledW)
        val pixels = IntArray(scaledW * scaledH)
        val scaled = Bitmap.createScaledBitmap(bitmap, scaledW, scaledH, true)
        // 右边和下边补黑：检测模型按这个约定训练
        val padded = Bitmap.createBitmap(scaledW, scaledH, Bitmap.Config.ARGB_8888)
        Canvas(padded).drawBitmap(scaled, 0f, 0f, null)
        padded.getPixels(pixels, 0, scaledW, 0, 0, scaledW, scaledH)
        scaled.recycle()
        val plane = scaledH * scaledW
        for (i in pixels.indices) {
            val p = pixels[i]
            // BGR 顺序：模型是按 BGR 导出的
            data[i] = ((p and 0xFF) / 255f - MEAN[0]) / STD[0]
            data[plane + i] = (((p shr 8) and 0xFF) / 255f - MEAN[1]) / STD[1]
            data[2 * plane + i] = (((p shr 16) and 0xFF) / 255f - MEAN[2]) / STD[2]
        }
        padded.recycle()
        val input = OnnxTensor.createTensor(env, FloatBuffer.wrap(data), longArrayOf(1, 3, scaledH.toLong(), scaledW.toLong()))
        val output = session.run(mapOf("x" to input))[0] as OnnxTensor
        val prob = FloatArray(scaledH * scaledW)
        val buffer = output.floatBuffer
        buffer.position(0)
        buffer.get(prob)
        input.close()
        output.close()
        val boxes = TextBoxes.find(prob, scaledW, scaledH)
        // 换算回原图坐标
        val sx = bitmap.width.toFloat() / scaledW
        val sy = bitmap.height.toFloat() / scaledH
        return boxes.map { box ->
            TextBox(
                (box.left * sx).toInt(),
                (box.top * sy).toInt(),
                (box.right * sx).toInt(),
                (box.bottom * sy).toInt(),
                box.score,
            )
        }
    }

    /**
     * 识别：每个文本行框裁下来、缩到固定高，送到识别模型，再 CTC 解码。
     *
     * 宽度一样的框攒成一批一起送进模型：识别模型支持一批多张，
     * 一张一张送的话，几十行文字要几十次推理，慢到不能忍。
     */
    private fun recognizeBoxes(
        session: OrtSession,
        bitmap: Bitmap,
        boxes: List<TextBox>,
        analysis: BoardDetector.Analysis,
    ): List<Line> {
        // 先把所有文本行裁下来
        val prepared = ArrayList<Prepared>(boxes.size)
        for ((index, box) in boxes.withIndex()) {
            val width = box.right - box.left
            val height = box.bottom - box.top
            if (width <= 0 || height <= 0) continue
            val crop = Bitmap.createBitmap(bitmap, box.left, box.top, width, height)
            // 和圈画、划线重叠得多的，说明这一行是被老师批注过的
            val board = analysis.isBoard(box.left, box.top, box.right, box.bottom)
            prepared.add(Prepared(box, index, crop, width, height, bucketWidth(width, height), board))
        }
        if (prepared.isEmpty()) return emptyList()
        // 按宽度分桶，同桶的一批一次推理：
        // 识别模型一次能算好几张，一张一张送的话，
        // 几十行文字要几十次推理，慢到不能忍。
        prepared.sortBy { it.bucket }
        val out = ArrayList<IndexedLine>(prepared.size)
        var start = 0
        while (start < prepared.size) {
            var end = start + 1
            while (end < prepared.size &&
                prepared[end].bucket == prepared[start].bucket &&
                end - start < MAX_BATCH
            ) {
                end++
            }
            val group = prepared.subList(start, end)
            out.addAll(runBatch(session, group))
            start = end
        }
        // 分组是按宽度排的，显示还得按原来的阅读顺序
        out.sortBy { it.order }
        val lines = ArrayList<Line>(out.size)
        for (item in out) lines.add(item.line)
        return lines
    }

    /** 一批文本行：拉成同一个宽度后一次推理，逐张解码。 */
    private fun runBatch(session: OrtSession, group: List<Prepared>): List<IndexedLine> {
        val batch = group.size
        // 统一拉成桶宽：同桶的行宽度本来就很接近，拉开一点不影响识别
        val targetW = group[0].bucket
        val plane = REC_HEIGHT * targetW
        val data = FloatArray(3 * plane * batch)
        for (k in group.indices) {
            val item = group[k]
            val resized = Bitmap.createScaledBitmap(item.crop, targetW, REC_HEIGHT, true)
            val pixels = IntArray(plane)
            resized.getPixels(pixels, 0, targetW, 0, 0, targetW, REC_HEIGHT)
            if (resized !== item.crop) resized.recycle()
            val base = k * 3 * plane
            // 通道顺序是 BGR：模型是按 BGR 导出的
            for (j in pixels.indices) {
                val p = pixels[j]
                data[base + j] = ((p shr 16) and 0xFF) / 255f
                data[base + plane + j] = ((p shr 8) and 0xFF) / 255f
                data[base + 2 * plane + j] = (p and 0xFF) / 255f
            }
        }
        for (item in group) item.crop.recycle()
        // 归一化到 -1..1
        for (i in data.indices) data[i] = (data[i] - 0.5f) / 0.5f
        val input = OnnxTensor.createTensor(
            env,
            FloatBuffer.wrap(data),
            longArrayOf(batch.toLong(), 3, REC_HEIGHT.toLong(), targetW.toLong()),
        )
        val output = session.run(mapOf("x" to input))[0] as OnnxTensor
        val shape = output.info.shape
        val steps = shape[1].toInt()
        val classes = shape[2].toInt()
        val all = FloatArray(batch * steps * classes)
        val buffer = output.floatBuffer
        buffer.position(0)
        buffer.get(all)
        input.close()
        output.close()
        val out = ArrayList<IndexedLine>(batch)
        for (k in 0 until batch) {
            val base = k * steps * classes
            val decoded = decode(all, base, steps, classes)
            val item = group[k]
            val box = item.box
            if (decoded.first.isNotBlank()) {
                val line = Line(
                    decoded.first,
                    decoded.second,
                    box.left,
                    box.top,
                    box.right,
                    box.bottom,
                    item.board,
                )
                out.add(IndexedLine(item.order, line))
            }
        }
        return out
    }

    /** 准备好的一行：框、原来的次序、裁下来的图和它的尺寸。 */
    private class Prepared(
        val box: TextBox,
        val order: Int,
        val crop: Bitmap,
        val width: Int,
        val height: Int,
        /** 这一行落到哪个宽度桶里：同桶的一批一次推理。 */
        val bucket: Int,
        /** 这一行是不是板书。 */
        val board: Boolean,
    )

    /** 认出来的一行，连着它在原图里的次序。 */
    private class IndexedLine(val order: Int, val line: Line)

    /**
     * CTC 解码：每一步取最大的字符，连续重复的只留一个，空白跳过。
     * 可信度取每一步那个最大字符的概率的平均值。
     */
    private fun decode(logits: FloatArray, offset: Int, steps: Int, classes: Int): Pair<String, Float> {
        val text = StringBuilder()
        var sum = 0f
        var count = 0
        var previous = -1
        for (t in 0 until steps) {
            val base = offset + t * classes
            var best = 0
            var bestValue = Float.NEGATIVE_INFINITY
            for (c in 0 until classes) {
                val v = logits[base + c]
                if (v > bestValue) {
                    bestValue = v
                    best = c
                }
            }
            // 模型输出本身就是概率（每行加起来是 1），直接取最大值。
            // 再 softmax 一遍只会白算几百万次 exp。
            if (best != previous && best != 0) {
                if (best < characters.size) {
                    text.append(characters[best])
                    sum += bestValue
                    count++
                }
            }
            previous = best
        }
        val confidence = if (count == 0) 0f else sum / count
        return text.toString() to confidence
    }

    companion object {
        private const val TAG = "AnchorNotes"

        /** 整个进程共用一份：模型 21 MB，会话还占原生内存。 */
        @Volatile
        private var sharedEngine: OcrEngine? = null

        /**
         * 拿进程里那一份 OCR 引擎。
         *
         * 以前每个 Activity 各自装一份模型：转屏一次、页面重建一次就多一份，
         * 跑久了内存一路涨，最后被系统杀掉。现在整个进程就一份，谁用都是它。
         */
        @Synchronized
        fun shared(context: Context): OcrEngine {
            var engine = sharedEngine
            if (engine == null) {
                engine = OcrEngine(context.applicationContext.assets)
                sharedEngine = engine
            }
            return engine
        }

        /** 模型放在 assets 的哪个目录下。 */
        const val MODEL_DIR = "ocr"

        private const val DET_MODEL = "det.onnx"
        private const val REC_MODEL = "rec.onnx"
        private const val DICT_FILE = "$MODEL_DIR/ppocrv5_dict.txt"

        /** CTC 的空白字符。 */
        private const val BLANK = "<blank>"

        /** 检测时把长边缩到这个大小。 */
        const val DET_LONG_SIDE = 960

        /** 识别时文本行的高度。 */
        const val REC_HEIGHT = 48

        /** 一批最多送几行。 */
        private const val MAX_BATCH = 8

        /** 宽度分桶的步长：同桶的行拉到同一个宽度，浪费在 32 像素以内。 */
        private const val BUCKET_STEP = 32

        /** 归一化用的均值和标准差（ImageNet）。 */
        private val MEAN = floatArrayOf(0.485f, 0.456f, 0.406f)
        private val STD = floatArrayOf(0.229f, 0.224f, 0.225f)

        /**
         * 一行文字该落到哪个宽度桶：按 48 高换算成宽度，再向上取到桶的整数倍。
         */
        fun bucketWidth(width: Int, height: Int): Int {
            val w = Math.round(REC_HEIGHT.toFloat() * width / height / 8f) * 8
            return ((w + BUCKET_STEP - 1) / BUCKET_STEP) * BUCKET_STEP
        }
    }
}
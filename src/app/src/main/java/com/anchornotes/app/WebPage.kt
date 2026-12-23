package com.anchornotes.app

/**
 * 网页模板。
 *
 * 笔记页和 OCR 页都用 WebView 显示，样式和脚本都写在这里。
 *
 * 滚动这块是关键：内容不停在变，如果每次都整页重载，
 * 滚动条就会跳来跳去，看着晕。所以更新内容时把滚动位置按住：
 * 原来在底部就继续贴底，用户拉上去了就停在用户看到的地方。
 */
object WebPage {

    /** 正文样式。 */
    private const val STYLE =
        "* { box-sizing: border-box; }\n" +
        "html, body { margin: 0; padding: 0; }\n" +
        // 正文：衬线字体、宽行距、两端对齐，像论文正文
        "body { padding: 14px 18px 30px; font-family: Georgia, \"Times New Roman\"," +
        " \"Songti SC\", \"Noto Serif CJK SC\", serif; font-size: 16px; line-height: 1.75;" +
        " color: #1a1a1a; background: #ffffff; -webkit-text-size-adjust: 100%; }\n" +
        // 标题：一级居中，二级带细线，像论文的章节层级
        "h1 { font-size: 1.32em; text-align: center; margin: .35em 0 .7em; font-weight: 700; letter-spacing: .02em; }\n" +
        "h2 { font-size: 1.14em; margin: 1.25em 0 .45em; padding-bottom: .16em;" +
        " border-bottom: 1px solid #c9ced4; font-weight: 700; }\n" +
        "h3 { font-size: 1.02em; margin: .95em 0 .3em; font-weight: 700; }\n" +
        "h4, h5 { font-size: 1em; margin: .8em 0 .25em; font-weight: 700; }\n" +
        "p { margin: .6em 0; text-align: justify; }\n" +
        "ul, ol { margin: .5em 0; padding-left: 1.6em; }\n" +
        "li { margin: .32em 0; }\n" +
        // 表格：三线表（期刊标准样式），列宽按内容自适应
        // 不给表格设宽度上限：列宽按内容定死，宽了让外层横向滑，而不是把列压扁换行
        ".tw { overflow-x: auto; margin: 1.1em 0; -webkit-overflow-scrolling: touch; }\n" +
        ".tw table { border-collapse: collapse; width: max-content; margin: 0;" +
        " font-size: .9em; table-layout: auto;" +
        " border-top: 1.5px solid #1f2328; border-bottom: 1.5px solid #1f2328; }\n" +
        ".tw th, .tw td { padding: 7px 14px; text-align: left; vertical-align: top;" +
        " word-break: normal; overflow-wrap: break-word; max-width: 24em; }\n" +
        ".tw thead th { border-bottom: 1px solid #6b7280; font-weight: 700; color: #111; text-align: center; }\n" +
        ".tw tbody tr:last-child td { border-bottom: none; }\n" +
        "code { background: #f4f4f5; padding: 1px 4px;" +
        " font-family: \"SFMono-Regular\", Consolas, \"Liberation Mono\", monospace; font-size: .88em; }\n" +
        "pre { background: #fafafa; border: 1px solid #e4e4e7; padding: 10px 12px; overflow-x: auto; line-height: 1.5; }\n" +
        "pre code { background: none; padding: 0; }\n" +
        "blockquote { margin: .9em 0; padding: .1em 0 .1em 1.4em; border-left: 2px solid #9aa0a6; color: #4b5563; }\n" +
        "hr { border: none; border-top: 1px solid #c9ced4; margin: 1.5em 0; }\n" +
        "a { color: #1a4d8f; text-decoration: underline; text-underline-offset: 2px; }\n" +
        "img { width: 60%; max-width: 100%; display: block; margin: .9em auto; border: 1px solid #e4e4e7; }\n" +
        ".ts { color: #b3b3b3; font-size: .78em; margin-left: .4em; font-weight: normal; }\n" +
        // 逐字渐变：新字一个个浮现，旧字一个个淡出
        ".tin { animation: tin .34s cubic-bezier(.22,.7,.3,1) both; }\n" +
        ".tout { animation: tout .26s ease-in both; }\n" +
        "@keyframes tin { from { opacity: 0; } to { opacity: 1; } }\n" +
        "@keyframes tout { from { opacity: 1; } to { opacity: 0; } }\n" +
        "@media (prefers-reduced-motion: reduce) { .tin { animation: none; }" +
        " .tout { animation: none; display: none; } }\n"

    /** OCR 页的样式：按坐标绝对定位。 */
    private const val OCR_STYLE =
        "* { box-sizing: border-box; }\n" +
        "html, body { margin: 0; padding: 0; }\n" +
        "body { padding: 8px 10px 24px; font-size: 12px; line-height: 1.2; color: #333;" +
        " background: #ffffff; -webkit-text-size-adjust: 100%; }\n" +
        ".meta { color: #888; font-size: 11px; margin-bottom: 8px; }\n" +
        ".stage { position: relative; width: 100%; }\n" +
        ".stage > div { position: absolute; }\n" +
        ".blk { position: absolute; white-space: pre; font-size: 12px; line-height: 1.15; }\n" +
        ".blk.board { color: #d32f2f; font-weight: 600; }\n" +
        ".shot { position: absolute; border: 1px solid rgba(0,0,0,.12); }\n"

    /**
     * 更新内容时按住滚动位置的脚本，顺带把字一个个换上去。
     *
     * 笔记每次更新都是整篇换掉，直接换会闪一下。
     * 这里先把新旧两段文字比一比：一样的字留在原位，
     * 不一样的字旧的一个个淡出、新的一个个浮现。
     */
    private val SCRIPT = """
        function setContent(html) {
            var c = document.getElementById('c');
            var y = window.pageYOffset;
            var atBottom = (window.innerHeight + y) >= (document.documentElement.scrollHeight - 8);
            var span = 0;
            if (ANIMATE && c.innerHTML && c.innerHTML !== html) {
                span = morph(c, html);
            } else {
                c.innerHTML = html;
            }
            var restore = function() {
                if (atBottom) { window.scrollTo(0, document.documentElement.scrollHeight); }
                else { window.scrollTo(0, y); }
            };
            restore(); setTimeout(restore, 80); setTimeout(restore, 500);
            if (span > 0) setTimeout(restore, span + 150);
        }

        function scrollBottom() { window.scrollTo(0, document.documentElement.scrollHeight); }

        // 每批动画一个号：清理的时候只删自己那一批，别把后来的也删了。
        var MORPH_SEQ = 0;

        // 把新内容替换进旧内容：不一样的字一个个淡出，新的字一个个浮现。
        function morph(c, html) {
            // 上一批没删完的旧字，先清掉
            var olds = c.querySelectorAll('.tout');
            for (var z = 0; z < olds.length; z++) {
                if (olds[z].parentNode) { olds[z].parentNode.removeChild(olds[z]); }
            }
            var tag = 'm' + (++MORPH_SEQ);
            var box = document.createElement('div');
            box.innerHTML = html;
            var oldText = collectTexts(c);
            var newText = collectTexts(box);
            var plan = buildPlan(oldText.text, newText.text);
            if (!plan) { c.innerHTML = html; return 0; }
            var total = applyPlan(box, newText.nodes, plan, tag);
            c.innerHTML = '';
            while (box.firstChild) { c.appendChild(box.firstChild); }
            setTimeout(function() {
                var outs = c.querySelectorAll('.tout[data-m=\'' + tag + '\']');
                for (var i = 0; i < outs.length; i++) {
                    if (outs[i].parentNode) { outs[i].parentNode.removeChild(outs[i]); }
                }
            }, total + 120);
            return total;
        }

        // 把页面上的文字按顺序收成一串，顺便记下每段文字在页面里的位置。
        function collectTexts(root) {
            var walker = document.createTreeWalker(root, NodeFilter.SHOW_TEXT, null);
            var nodes = [], text = '', n;
            while ((n = walker.nextNode())) {
                var v = n.nodeValue || '';
                if (v.length === 0) continue;
                nodes.push({ node: n, start: text.length, len: v.length });
                text += v;
            }
            return { nodes: nodes, text: text };
        }

        // 一段一段地比：段短了错位影响小，算得也快
        var CHUNK = 250;

        // 找出两段文字哪里不一样：一样的留着，不一样的标出来。
        function buildPlan(a, b) {
            var n = a.length, m = b.length;
            if (n > 80000 || m > 80000) return null;
            var marks = new Uint8Array(m);
            var dels = [];
            var ai = 0, bi = 0;
            while (ai < n || bi < m) {
                var aEnd = Math.min(ai + CHUNK, n);
                var bEnd = Math.min(bi + CHUNK, m);
                var p = 0;
                while (ai + p < aEnd && bi + p < bEnd && a.charCodeAt(ai + p) === b.charCodeAt(bi + p)) p++;
                var s = 0;
                while (s < (aEnd - ai - p) && s < (bEnd - bi - p) &&
                    a.charCodeAt(aEnd - 1 - s) === b.charCodeAt(bEnd - 1 - s)) s++;
                var midA = a.substring(ai + p, aEnd - s);
                var midB = b.substring(bi + p, bEnd - s);
                if (midA.length * midB.length > 300000) {
                    // 改得太多，算不过来：这一段整块换掉
                    if (midA.length > 0) dels.push({ pos: bi + p, text: midA });
                    for (var q = 0; q < midB.length; q++) marks[bi + p + q] = 1;
                } else {
                    charDiff(midA, midB, bi + p, marks, dels);
                }
                ai = aEnd;
                bi = bEnd;
            }
            return { marks: marks, dels: dels };
        }

        // 两个字串逐字比：一样的算保留，新的是新增，旧的是要删的。
        function charDiff(a, b, bOff, marks, dels) {
            var n = a.length, m = b.length;
            if (n === 0 && m === 0) return;
            if (n === 0) { for (var t = 0; t < m; t++) marks[bOff + t] = 1; return; }
            if (m === 0) { dels.push({ pos: bOff, text: a }); return; }
            var W = m + 1;
            var dp = new Int32Array((n + 1) * W);
            var i, j;
            for (i = n - 1; i >= 0; i--) {
                var ci = a.charCodeAt(i);
                for (j = m - 1; j >= 0; j--) {
                    dp[i * W + j] = (ci === b.charCodeAt(j))
                        ? dp[(i + 1) * W + j + 1] + 1
                        : Math.max(dp[(i + 1) * W + j], dp[i * W + j + 1]);
                }
            }
            i = 0; j = 0;
            while (i < n && j < m) {
                if (a.charCodeAt(i) === b.charCodeAt(j)) { i++; j++; }
                else if (dp[(i + 1) * W + j] >= dp[i * W + j + 1]) {
                    dels.push({ pos: bOff + j, text: a.charAt(i) });
                    i++;
                } else {
                    marks[bOff + j] = 1;
                    j++;
                }
            }
            while (i < n) { dels.push({ pos: bOff + m, text: a.charAt(i) }); i++; }
            while (j < m) { marks[bOff + j] = 1; j++; }
        }

        // 把差出来的结果做成动画：新字套 tin，旧字套 tout，延迟一个一个往后排。
        function applyPlan(root, nodes, plan, tag) {
            var marks = plan.marks, dels = plan.dels;
            var groups = {}, order = [], t, d, p, q;
            for (d = 0; d < dels.length; d++) {
                p = dels[d].pos;
                if (groups[p] === undefined) { groups[p] = ''; order.push(p); }
                groups[p] += dels[d].text;
            }
            var addCount = 0;
            for (t = 0; t < marks.length; t++) { if (marks[t] === 1) addCount++; }
            var delCount = 0;
            for (d = 0; d < order.length; d++) { delCount += groups[order[d]].length; }
            var total = addCount + delCount;
            // 字太多就加快，别让动画拖太久
            var step = 18;
            if (total > 0 && total * step > 1500) { step = Math.max(2, Math.floor(1500 / total)); }
            var inDelay = 0, outDelay = 0;
            var pos = 0, lastParent = null;
            for (var k = 0; k < nodes.length; k++) {
                var node = nodes[k].node;
                var txt = node.nodeValue || '';
                if (!node.parentNode) { pos += txt.length; continue; }
                var frag = document.createDocumentFragment();
                var buf = '';
                for (var i = 0; i < txt.length; i++) {
                    if (groups[pos] !== undefined) {
                        if (buf) { frag.appendChild(document.createTextNode(buf)); buf = ''; }
                        var olds = groups[pos];
                        for (q = 0; q < olds.length; q++) {
                            var s1 = document.createElement('span');
                            s1.className = 'tout';
                            s1.setAttribute('data-m', tag);
                            s1.style.animationDelay = outDelay + 'ms';
                            outDelay += step;
                            s1.textContent = olds.charAt(q);
                            frag.appendChild(s1);
                        }
                    }
                    if (marks[pos] === 1) {
                        if (buf) { frag.appendChild(document.createTextNode(buf)); buf = ''; }
                        var s2 = document.createElement('span');
                        s2.className = 'tin';
                        s2.style.animationDelay = inDelay + 'ms';
                        inDelay += step;
                        s2.textContent = txt.charAt(i);
                        frag.appendChild(s2);
                    } else {
                        buf += txt.charAt(i);
                    }
                    pos++;
                }
                if (buf) { frag.appendChild(document.createTextNode(buf)); buf = ''; }
                lastParent = node.parentNode;
                node.parentNode.replaceChild(frag, node);
            }
            if (groups[marks.length] !== undefined && lastParent) {
                var tail = groups[marks.length];
                for (q = 0; q < tail.length; q++) {
                    var s3 = document.createElement('span');
                    s3.className = 'tout';
                    s3.setAttribute('data-m', tag);
                    s3.style.animationDelay = outDelay + 'ms';
                    outDelay += step;
                    s3.textContent = tail.charAt(q);
                    lastParent.appendChild(s3);
                }
            }
            return Math.max(inDelay, outDelay) + 400;
        }
    """.trimIndent()

    /** 笔记页：更新的时候一个字一个字地换。 */
    fun note(body: String): String = page(body, STYLE, true)

    /** OCR 页：内容按坐标摆着，一个字一个字地换会错位，所以不动画。 */
    fun ocr(body: String): String = page(body, OCR_STYLE, false)

    /** 拼一个页面。 */
    private fun page(body: String, style: String, animate: Boolean): String =
        "<!DOCTYPE html><html><head><meta charset=\"utf-8\">\n" +
        "<meta name=\"viewport\" content=\"width=device-width, initial-scale=1\">\n" +
        "<style>" + style + "</style></head>\n" +
        "<body><div id=\"c\">" + body + "</div>\n" +
        "<script>var ANIMATE = " + (if (animate) "true" else "false") + ";\n" +
        SCRIPT + "</script></body></html>"
}

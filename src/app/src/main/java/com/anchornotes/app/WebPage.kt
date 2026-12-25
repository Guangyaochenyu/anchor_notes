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
        // 截图锚点：图也能点，点一下跳回视频的那一刻
        ".shot { display: block; }\n" +
        ".shot img { cursor: pointer; }\n" +
        ".shot:hover img { border-color: #1a4d8f; }\n" +
        // 时间戳是个入口：点一下就跳到视频的对应位置
        ".ts { color: #b3b3b3; font-size: .78em; margin-left: .4em; font-weight: normal;" +
        " cursor: pointer; border-bottom: 1px dotted #c9ced4; }\n" +
        ".ts:hover { color: #1a4d8f; border-bottom-color: #1a4d8f; }\n" +
        // 正在讲的那一条：淡淡地染一下，让人知道笔记跟到哪了
        ".cur { background: #fff7e0; }\n" +
        // 逐字渐变：新字一个个浮现，旧字一个个淡出
        ".tin { animation: tin .34s cubic-bezier(.22,.7,.3,1) both; }\n" +
        ".tout { animation: tout .26s ease-in both; }\n" +
        // 新条目整体轻轻淡入：列表的小圆点跟首字一起出来，别先孤零零挂一个点
        ".tinitem { animation: tin .22s ease-out both; }\n" +
        "@keyframes tin { from { opacity: 0; } to { opacity: 1; } }\n" +
        "@keyframes tout { from { opacity: 1; } to { opacity: 0; } }\n" +
        "@media (prefers-reduced-motion: reduce) { .tin { animation: none; }" +
        " .tout { animation: none; display: none; } .tinitem { animation: none; } }\n"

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
     * 更新内容时按住滚动位置的脚本，顺带把新加的字一个个打上去。
     *
     * 模型每次更新都会把整篇笔记重新返回，但真正新讲的往往只有一两条。
     * 所以这里按「条目」来比：
     * 一模一样的条目原样留着，一个字都不动，也不重新排版；
     * 新加的条目一个字一个字浮现；
     * 去掉或者改写掉的条目一个字一个字淡出。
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

        // 把新内容替换进旧内容：没变的原样留着，新加的一个个字浮现，去掉的一个个淡出。
        function morph(c, html) {
            // 上一批没删完的旧字，先清掉
            var olds = c.querySelectorAll('.tout');
            for (var z = 0; z < olds.length; z++) {
                if (olds[z].parentNode) { olds[z].parentNode.removeChild(olds[z]); }
            }
            var tag = 'm' + (++MORPH_SEQ);
            var box = document.createElement('div');
            box.innerHTML = html;

            var oldBlocks = blocks(c);
            var newBlocks = blocks(box);
            var pairs = blockDiff(oldBlocks, newBlocks);
            var matchedOld = {}, matchedNew = {};
            for (var i = 0; i < pairs.length; i++) {
                matchedOld[pairs[i][0]] = pairs[i][1];
                matchedNew[pairs[i][1]] = pairs[i][0];
            }

            // 先数要动多少字，好定节奏
            var addChars = 0, delChars = 0, k;
            for (k = 0; k < newBlocks.length; k++) {
                if (matchedNew[k] === undefined) addChars += textLength(newBlocks[k]);
            }
            for (k = 0; k < oldBlocks.length; k++) {
                if (matchedOld[k] === undefined) delChars += textLength(oldBlocks[k]);
            }
            var total = addChars + delChars;
            var step = 18;
            // 字太多就加快，别让动画拖太久
            if (total > 0 && total * step > 1500) { step = Math.max(2, Math.floor(1500 / total)); }
            var inDelay = { v: 0 }, outDelay = { v: 0 };

            var holder = document.createElement('div');
            // 新顺序：能对上的直接用旧条目（一个字都不动），对不上的用新条目，逐字浮现
            for (var j = 0; j < newBlocks.length; j++) {
                if (matchedNew[j] !== undefined) {
                    settle(oldBlocks[matchedNew[j]]);
                    holder.appendChild(oldBlocks[matchedNew[j]]);
                } else {
                    markChars(newBlocks[j], 'tin', inDelay, step, tag);
                    holder.appendChild(newBlocks[j]);
                }
            }
            // 旧条目里没被对上的：挪到最后，逐字淡出
            for (var i2 = 0; i2 < oldBlocks.length; i2++) {
                if (matchedOld[i2] === undefined) {
                    markChars(oldBlocks[i2], 'tout', outDelay, step, tag);
                    holder.appendChild(oldBlocks[i2]);
                }
            }
            while (holder.firstChild) { c.appendChild(holder.firstChild); }

            var span = Math.max(inDelay.v, outDelay.v) + 400;
            setTimeout(function() {
                var outs = c.querySelectorAll('.tout[data-m="' + tag + '"]');
                for (var q = 0; q < outs.length; q++) {
                    if (outs[q].parentNode) { outs[q].parentNode.removeChild(outs[q]); }
                }
            }, span + 120);
            return span;
        }

        // 页面上的条目：标题、段落各算一条，列表里一项算一条。
        function blocks(root) {
            var out = [];
            var kids = root.children;
            for (var i = 0; i < kids.length; i++) {
                var n = kids[i];
                var name = n.tagName.toLowerCase();
                if (name === 'ul' || name === 'ol') {
                    for (var j = 0; j < n.children.length; j++) out.push(n.children[j]);
                } else {
                    out.push(n);
                }
            }
            return out;
        }

        // 条目的身份：去掉时间戳和空白后的文字。
        function blockKey(el) {
            var copy = el.cloneNode(true);
            var spans = copy.querySelectorAll('.ts');
            for (var i = 0; i < spans.length; i++) {
                if (spans[i].parentNode) { spans[i].parentNode.removeChild(spans[i]); }
            }
            return (copy.textContent || '').replace(/\s+/g, ' ').trim();
        }

        // 条目有多少字。
        function textLength(el) { return (el.textContent || '').length; }

        // 比出哪些条目是同一个：给出一对一对的编号。
        function blockDiff(oldBlocks, newBlocks) {
            var n = oldBlocks.length, m = newBlocks.length;
            if (n === 0 || m === 0) return [];
            var keys = [], nkeys = [], i;
            for (i = 0; i < n; i++) keys.push(blockKey(oldBlocks[i]));
            for (i = 0; i < m; i++) nkeys.push(blockKey(newBlocks[i]));
            var W = m + 1;
            var dp = new Int32Array((n + 1) * W);
            for (i = n - 1; i >= 0; i--) {
                for (var j = m - 1; j >= 0; j--) {
                    dp[i * W + j] = (keys[i] === nkeys[j])
                        ? dp[(i + 1) * W + j + 1] + 1
                        : Math.max(dp[(i + 1) * W + j], dp[i * W + j + 1]);
                }
            }
            var pairs = [];
            i = 0; var j = 0;
            while (i < n && j < m) {
                if (keys[i] === nkeys[j]) { pairs.push([i, j]); i++; j++; }
                else if (dp[(i + 1) * W + j] >= dp[i * W + j + 1]) { i++; }
                else { j++; }
            }
            return pairs;
        }

        // 旧条目拿去复用前，先把动画痕迹擦掉：它已经显示到位了，别再动一下。
        function settle(el) {
            if (el.classList) { el.classList.remove('tinitem'); }
            var spans = el.querySelectorAll('.tin');
            for (var i = 0; i < spans.length; i++) { spans[i].classList.remove('tin'); }
        }

        // 点时间戳：跳到视频的对应位置
        // 往上找带 data-t0 的祖先：动画会把时间戳里的字拆成一个个小 span，
        // 真点到的是里面那一个，字不一定落在时间戳自己身上。
        document.addEventListener('click', function(e) {
            var el = e.target;
            if (!el || !el.closest) return;
            var ts = el.closest('[data-t0]');
            if (!ts) return;
            var t0 = ts.getAttribute('data-t0');
            if (!t0) return;
            location.href = 'stamp?ms=' + t0;
        });

        // 视频走到哪里，笔记里的哪一条就亮起来
        function highlight(ms) {
            var spans = document.querySelectorAll('#c .ts');
            var best = null;
            var bestT = -1;
            for (var i = 0; i < spans.length; i++) {
                var t0 = parseInt(spans[i].getAttribute('data-t0') || '-1', 10);
                if (t0 < 0 || t0 > ms) continue;
                if (t0 >= bestT) { bestT = t0; best = spans[i]; }
            }
            var old = document.querySelectorAll('#c .cur');
            for (var j = 0; j < old.length; j++) { old[j].classList.remove('cur'); }
            if (!best) return;
            var row = best.parentNode;
            if (!row || !row.classList) return;
            row.classList.add('cur');
            if (row.scrollIntoViewIfNeeded) {
                try { row.scrollIntoViewIfNeeded({ block: 'center' }); } catch (e2) { row.scrollIntoView(); }
            } else if (row.scrollIntoView) {
                row.scrollIntoView({ block: 'center' });
            }
        }

        // 把条目里的字逐个套上动画类，延迟一个一个往后排。
        function markChars(el, cls, delayRef, step, tag) {
            if (cls === 'tin' && el.classList) { el.classList.add('tinitem'); }
            var walker = document.createTreeWalker(el, NodeFilter.SHOW_TEXT, null);
            var nodes = [], n;
            while ((n = walker.nextNode())) {
                // 时间戳不拆字：它是入口，拆成一个个小 span 就不好点了
                var p = n.parentNode;
                if (p && p.closest && p.closest('.ts')) continue;
                nodes.push(n);
            }
            for (var k = 0; k < nodes.length; k++) {
                var node = nodes[k];
                var txt = node.nodeValue || '';
                if (!txt) continue;
                var frag = document.createDocumentFragment();
                for (var i = 0; i < txt.length; i++) {
                    var s = document.createElement('span');
                    s.className = cls;
                    s.setAttribute('data-m', tag);
                    s.style.animationDelay = delayRef.v + 'ms';
                    delayRef.v += step;
                    s.textContent = txt.charAt(i);
                    frag.appendChild(s);
                }
                node.parentNode.replaceChild(frag, node);
            }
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

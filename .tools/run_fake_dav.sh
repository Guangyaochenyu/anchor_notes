#!/bin/bash
# 本地假 WebDAV 服务器：给 App 的 WebDAV 同步做端到端验证用。
#
# 做的事：
#   1. 在容器里编译并常驻跑 .tools/fake_dav/FakeDav.java（只用 JDK 自带的
#      com.sun.net.httpserver，不引第三方依赖）；
#   2. 用 adb reverse 把模拟器的 127.0.0.1:8081 转到容器里的 8081，
#      App 那边把服务器地址填 http://127.0.0.1:8081/dav/ 就能连上
#      （明文放行 127.0.0.1 是 network_security_config.xml 里特意开的）；
#   3. 自检一遍协议动作。
#
# 用法：
#   bash .tools/run_fake_dav.sh start    起服务器 + 建立反向映射
#   bash .tools/run_fake_dav.sh stop     停掉服务器
#   bash .tools/run_fake_dav.sh status   看它在不在
#   bash .tools/run_fake_dav.sh check    跑一遍协议自检
#
# 容器里的 java 要 LANG=C.utf8，不然中文路径会 InvalidPathException。
set -u
cd "$(dirname "$0")/.." || exit 1

CONTAINER=${DAV_CONTAINER:-project_shihen}
PORT=${DAV_PORT:-8081}
SRC=.tools/fake_dav/FakeDav.java
DAV_USER=davuser
DAV_PASS=davpass

# 容器里跑一段脚本：从 stdin 进去，免得两层 shell 的引号打架。
# 需要用到的宿主机变量靠 -e 传进容器环境。
docker_run() {
    docker exec -i -e DAV_PORT="$PORT" -e DAV_USER="$DAV_USER" -e DAV_PASS="$DAV_PASS" "$CONTAINER" bash -s
}

# 停掉容器里所有的 java 进程。
# 按进程名（comm）筛，别用 pkill -f：那玩意匹配整条命令行，
# 会把执行它的这个 shell 一起杀掉。
kill_java() {
    docker_run <<'INNER'
for p in $(ps -eo pid,comm | awk '$2=="java"{print $1}'); do
    kill "$p" 2>/dev/null
done
sleep 1
INNER
}

case "${1:-start}" in
    start)
        echo "[dav] 编译服务器"
        docker cp "$SRC" "$CONTAINER:/tmp/FakeDav.java" || exit 1
        docker_run <<'INNER' || exit 1
cd /tmp
javac -encoding UTF-8 -d /tmp/fakedav-classes FakeDav.java
INNER
        echo "[dav] 停掉旧的，起新的"
        kill_java
        docker_run <<'INNER' || exit 1
export LANG=C.utf8 LC_ALL=C.utf8
FAKE_DAV_PORT=$DAV_PORT nohup java -Dfile.encoding=UTF-8 -Dsun.jnu.encoding=UTF-8 \
    -cp /tmp/fakedav-classes FakeDav > /tmp/fakedav.out 2>&1 &
sleep 3
cat /tmp/fakedav.out
grep -q "fake webdav on" /tmp/fakedav.out || exit 1
INNER
        echo "[dav] 建立反向映射（模拟器 127.0.0.1:$PORT → 容器 $PORT）"
        docker_run <<'INNER'
A=/opt/android-sdk/platform-tools/adb
$A reverse tcp:$DAV_PORT tcp:$DAV_PORT && echo REVERSE_OK
$A reverse --list
INNER
        echo "[dav] 好了。App 里服务器地址填 http://127.0.0.1:$PORT/dav/ 账号 $DAV_USER 密码 $DAV_PASS"
        ;;
    stop)
        kill_java
        echo "[dav] 停了"
        ;;
    status)
        docker_run <<'INNER'
ps -eo pid,comm | grep java || echo "没在跑"
curl -s -o /dev/null -w "PROPFIND=%{http_code}\n" -u $DAV_USER:$DAV_PASS \
    -X PROPFIND -H "Depth: 1" http://127.0.0.1:$DAV_PORT/dav/ 2>/dev/null
INNER
        ;;
    check)
        docker_run <<'INNER'
export LANG=C.utf8 LC_ALL=C.utf8
B=http://127.0.0.1:$DAV_PORT/dav
A="-u $DAV_USER:$DAV_PASS"
F=%E9%94%9A%E7%82%B9%E7%AC%94%E8%AE%B0
echo "--- 1) 没认证该 401"
curl -s -o /dev/null -w "%{http_code}\n" -X PROPFIND -H "Depth: 1" $B/
echo "--- 2) 建文件夹"
curl -s -o /dev/null -w "%{http_code}\n" $A -X MKCOL "$B/$F"
echo "--- 3) 建过了该 405"
curl -s -o /dev/null -w "%{http_code}\n" $A -X MKCOL "$B/$F"
echo "--- 4) 写文件"
# 文件名得先 URL 编码：curl 不会自己编码路径里的中文
printf '# 标题\n\n正文\n' > /tmp/dav_check.md
curl -s -o /dev/null -w "%{http_code}\n" $A -T /tmp/dav_check.md "$B/$F/%E6%A3%80%E6%9F%A5.md"
echo "--- 5) 列目录（带 body 的 PROPFIND 是标准用法，服务器得收）"
curl -s $A -X PROPFIND -H "Depth: 1" \
    --data-binary '<?xml version="1.0"?><d:propfind xmlns:d="DAV:"><d:prop><d:getlastmodified/></d:prop></d:propfind>' \
    "$B/$F/" | head -c 260
echo
echo "--- 6) 读回来"
curl -s $A "$B/$F/%E6%A3%80%E6%9F%A5.md"
echo "--- 7) 错密码该 401"
curl -s -o /dev/null -w "%{http_code}\n" -u $DAV_USER:错密码 -X PROPFIND -H "Depth: 1" $B/
INNER
        ;;
    *)
        echo "用法: $0 {start|stop|status|check}"
        exit 1
        ;;
esac

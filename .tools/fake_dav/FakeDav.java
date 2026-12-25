import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpHandler;
import com.sun.net.httpserver.HttpServer;

import java.io.IOException;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.URLDecoder;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.time.Instant;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.Executors;

/**
 * 一个够用的假 WebDAV 服务器：给我们 App 的 WebDavClient 做端到端验证。
 *
 * 只用 JDK 自带的 com.sun.net.httpserver，不引任何第三方依赖。
 * 会做的动作：PROPFIND 列目录、MKCOL 建文件夹、PUT 写文件、GET 读文件、
 * DELETE 删文件、HEAD 看大小，外加 Basic 认证。
 */
public class FakeDav {

    /** 根目录：URL 里的路径都落在这下面。 */
    private static Path root;

    private static String user;

    private static String pass;

    /** HTTP 日期格式，跟真实服务器一致。 */
    private static final DateTimeFormatter RFC1123 =
            DateTimeFormatter.ofPattern("EEE, dd MMM yyyy HH:mm:ss 'GMT'", Locale.US).withZone(ZoneOffset.UTC);

    public static void main(String[] args) throws Exception {
        int port = Integer.parseInt(env("FAKE_DAV_PORT", "8081"));
        root = Paths.get(env("FAKE_DAV_ROOT", "/tmp/fakedav"));
        user = env("FAKE_DAV_USER", "davuser");
        pass = env("FAKE_DAV_PASS", "davpass");
        Files.createDirectories(root);
        HttpServer server = HttpServer.create(new InetSocketAddress("0.0.0.0", port), 0);
        server.createContext("/", new Dav());
        server.setExecutor(Executors.newFixedThreadPool(4));
        server.start();
        System.out.println("fake webdav on 0.0.0.0:" + port + " root=" + root);
    }

    private static String env(String key, String fallback) {
        String v = System.getenv(key);
        return v == null || v.isEmpty() ? fallback : v;
    }

    private static class Dav implements HttpHandler {

        @Override
        public void handle(HttpExchange ex) throws IOException {
            try {
                if (!authed(ex)) {
                    ex.getResponseHeaders().set("WWW-Authenticate", "Basic realm=\"fake-dav\"");
                    reply(ex, 401, new byte[0], null);
                    return;
                }
                String method = ex.getRequestMethod();
                String rel = relative(ex.getRequestURI().getRawPath());
                if (rel == null) {
                    reply(ex, 403, "forbidden".getBytes(StandardCharsets.UTF_8), null);
                    return;
                }
                switch (method) {
                    case "OPTIONS":
                        ex.getResponseHeaders().set("DAV", "1, 2");
                        ex.getResponseHeaders().set("Allow", "OPTIONS, PROPFIND, GET, HEAD, PUT, DELETE, MKCOL");
                        reply(ex, 200, new byte[0], null);
                        return;
                    case "PROPFIND":
                        propfind(ex, rel);
                        return;
                    case "MKCOL":
                        mkcol(ex, rel);
                        return;
                    case "PUT":
                        put(ex, rel);
                        return;
                    case "GET":
                        get(ex, rel, false);
                        return;
                    case "HEAD":
                        get(ex, rel, true);
                        return;
                    case "DELETE":
                        delete(ex, rel);
                        return;
                    default:
                        reply(ex, 405, "method not allowed".getBytes(StandardCharsets.UTF_8), null);
                }
            } catch (Throwable t) {
                try {
                    reply(ex, 500, String.valueOf(t).getBytes(StandardCharsets.UTF_8), null);
                } catch (Throwable ignored) {
                    // 已经回过了就算了
                }
            } finally {
                ex.close();
            }
        }

        /** 认证：Basic davuser:davpass。 */
        private static boolean authed(HttpExchange ex) {
            String head = ex.getRequestHeaders().getFirst("Authorization");
            if (head == null || !head.startsWith("Basic ")) {
                return false;
            }
            try {
                String raw = new String(Base64.getDecoder().decode(head.substring(6).trim()), StandardCharsets.UTF_8);
                return raw.equals(user + ":" + pass);
            } catch (Exception e) {
                return false;
            }
        }

        /** URL 路径 -> 根目录下的相对路径；越界就返回 null。 */
        private static String relative(String rawPath) {
            String decoded = URLDecoder.decode(rawPath, StandardCharsets.UTF_8);
            while (decoded.startsWith("/")) {
                decoded = decoded.substring(1);
            }
            Path target = root.resolve(decoded).normalize();
            if (!target.startsWith(root)) {
                return null;
            }
            return decoded;
        }

        private static Path diskOf(String rel) {
            return root.resolve(rel).normalize();
        }

        /** 列出目录：返回 multistatus。 */
        private static void propfind(HttpExchange ex, String rel) throws IOException {
            drain(ex);
            Path target = diskOf(rel);
            if (!Files.exists(target)) {
                reply(ex, 404, "not found".getBytes(StandardCharsets.UTF_8), null);
                return;
            }
            List<String> rows = new ArrayList<String>();
            if (Files.isDirectory(target)) {
                rows.add(response(rel, true, 0, 0L));
                try (java.util.stream.Stream<Path> kids = Files.list(target)) {
                    for (Path kid : kids.sorted().toArray(Path[]::new)) {
                        String name = kid.getFileName().toString();
                        String childRel = rel.isEmpty() ? name : rel + "/" + name;
                        boolean dir = Files.isDirectory(kid);
                        long size = dir ? 0L : Files.size(kid);
                        long modified = Files.getLastModifiedTime(kid).toMillis();
                        rows.add(response(childRel, dir, size, modified));
                    }
                }
            } else {
                long size = Files.size(target);
                long modified = Files.getLastModifiedTime(target).toMillis();
                rows.add(response(rel, false, size, modified));
            }
            StringBuilder sb = new StringBuilder();
            sb.append("<?xml version=\"1.0\" encoding=\"utf-8\"?>");
            sb.append("<D:multistatus xmlns:D=\"DAV:\">");
            for (String row : rows) {
                sb.append(row);
            }
            sb.append("</D:multistatus>");
            byte[] body = sb.toString().getBytes(StandardCharsets.UTF_8);
            ex.getResponseHeaders().set("Content-Type", "application/xml; charset=\"utf-8\"");
            reply(ex, 207, body, null);
        }

        /** 一个 response 节点。 */
        private static String response(String rel, boolean dir, long size, long modified) {
            // rel 末尾本来就可能带斜杠，别再补一个，href 里出现 // 不像话
            String clean = rel.endsWith("/") && rel.length() > 1 ? rel.substring(0, rel.length() - 1) : rel;
            String href = "/" + encodePath(clean) + (dir ? "/" : "");
            StringBuilder prop = new StringBuilder();
            if (dir) {
                prop.append("<D:resourcetype><D:collection/></D:resourcetype>");
                prop.append("<D:getlastmodified>").append(RFC1123.format(Instant.ofEpochMilli(modified))).append("</D:getlastmodified>");
            } else {
                prop.append("<D:resourcetype/>");
                prop.append("<D:getlastmodified>").append(RFC1123.format(Instant.ofEpochMilli(modified))).append("</D:getlastmodified>");
                prop.append("<D:getcontentlength>").append(size).append("</D:getcontentlength>");
                prop.append("<D:getcontenttype>text/markdown</D:getcontenttype>");
            }
            return "<D:response><D:href>" + escape(href) + "</D:href><D:propstat><D:prop>"
                    + prop + "</D:prop><D:status>HTTP/1.1 200 OK</D:status></D:propstat></D:response>";
        }

        /** 建文件夹：已经在了就回 405，客户端会当成成功。 */
        private static void mkcol(HttpExchange ex, String rel) throws IOException {
            drain(ex);
            Path target = diskOf(rel);
            if (Files.exists(target)) {
                reply(ex, 405, "method not allowed".getBytes(StandardCharsets.UTF_8), null);
                return;
            }
            Files.createDirectories(target);
            reply(ex, 201, new byte[0], null);
        }

        /** 写文件。 */
        private static void put(HttpExchange ex, String rel) throws IOException {
            byte[] body = ex.getRequestBody().readAllBytes();
            Path target = diskOf(rel);
            boolean existed = Files.exists(target);
            if (target.getParent() != null) {
                Files.createDirectories(target.getParent());
            }
            Files.write(target, body);
            reply(ex, existed ? 204 : 201, new byte[0], null);
        }

        /** 读文件。 */
        private static void get(HttpExchange ex, String rel, boolean headOnly) throws IOException {
            Path target = diskOf(rel);
            if (!Files.exists(target) || Files.isDirectory(target)) {
                reply(ex, 404, "not found".getBytes(StandardCharsets.UTF_8), null);
                return;
            }
            byte[] body = Files.readAllBytes(target);
            ex.getResponseHeaders().set("Content-Type", "text/markdown; charset=utf-8");
            ex.getResponseHeaders().set("Last-Modified",
                    RFC1123.format(Instant.ofEpochMilli(Files.getLastModifiedTime(target).toMillis())));
            if (headOnly) {
                reply(ex, 200, new byte[0], null);
                return;
            }
            reply(ex, 200, body, null);
        }

        /** 删文件。 */
        private static void delete(HttpExchange ex, String rel) throws IOException {
            drain(ex);
            Path target = diskOf(rel);
            if (!Files.exists(target)) {
                reply(ex, 404, "not found".getBytes(StandardCharsets.UTF_8), null);
                return;
            }
            Files.delete(target);
            reply(ex, 204, new byte[0], null);
        }

        /**
         * 把请求体读掉，不然连接会卡住。
         *
         * 不看 body 有没有、内容是什么：
         * PROPFIND 带 body 是标准用法（body 里说要看哪些属性），
         * 真服务器都收，不能因为这个就报错。
         */
        private static void drain(HttpExchange ex) throws IOException {
            ex.getRequestBody().readAllBytes();
        }

        /** 回一句。 */
        private static void reply(HttpExchange ex, int code, byte[] body, String type) throws IOException {
            if (type != null) {
                ex.getResponseHeaders().set("Content-Type", type);
            }
            if (code == 204 || code == 304 || (body.length == 0 && code != 200)) {
                ex.sendResponseHeaders(code, -1);
                return;
            }
            ex.sendResponseHeaders(code, body.length);
            OutputStream out = ex.getResponseBody();
            out.write(body);
            out.flush();
        }

        /** 路径里的中文要编码成 %XX。 */
        private static String encodePath(String rel) {
            String[] parts = rel.split("/", -1);
            StringBuilder sb = new StringBuilder();
            for (int i = 0; i < parts.length; i++) {
                if (i > 0) {
                    sb.append("/");
                }
                if (!parts[i].isEmpty()) {
                    sb.append(URLEncoder.encode(parts[i], StandardCharsets.UTF_8).replace("+", "%20"));
                }
            }
            return sb.toString();
        }

        private static String escape(String text) {
            return text.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;");
        }
    }
}

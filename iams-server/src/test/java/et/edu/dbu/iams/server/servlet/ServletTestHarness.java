package et.edu.dbu.iams.server.servlet;

import jakarta.servlet.ReadListener;
import jakarta.servlet.ServletContext;
import jakarta.servlet.ServletInputStream;
import jakarta.servlet.http.Cookie;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;

import java.io.ByteArrayInputStream;
import java.io.PrintWriter;
import java.io.StringWriter;
import java.lang.reflect.Proxy;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Lightweight dynamic-proxy Servlet test harness for unit testing filters and servlets
 * without external mocking frameworks.
 */
public final class ServletTestHarness {

    private ServletTestHarness() {
    }

    public static ServletContext stubServletContext() {
        Map<String, Object> attrs = new HashMap<>();
        return (ServletContext) Proxy.newProxyInstance(
                ServletTestHarness.class.getClassLoader(),
                new Class<?>[]{ServletContext.class},
                (proxy, method, args) -> switch (method.getName()) {
                    case "getAttribute" -> attrs.get(args[0]);
                    case "setAttribute" -> {
                        attrs.put((String) args[0], args[1]);
                        yield null;
                    }
                    case "removeAttribute" -> {
                        attrs.remove(args[0]);
                        yield null;
                    }
                    default -> defaultReturn(method.getReturnType());
                }
        );
    }

    public static HttpServletRequest stubRequest(
            String method,
            String uri,
            String body,
            boolean secure,
            String remoteAddr,
            String serverName,
            Map<String, String> headers,
            ServletContext servletContext
    ) {
        return stubRequest("", method, uri, body, secure, remoteAddr, serverName, headers, servletContext);
    }

    public static HttpServletRequest stubRequest(
            String contextPath,
            String method,
            String fullUriWithOptionalQuery,
            String body,
            boolean secure,
            String remoteAddr,
            String serverName,
            Map<String, String> headers,
            ServletContext servletContext
    ) {
        Map<String, Object> attrs = new HashMap<>();
        Map<String, String> lowerHeaders = new HashMap<>();
        if (headers != null) {
            headers.forEach((k, v) -> lowerHeaders.put(k.toLowerCase(), v));
        }
        String cleanContext = contextPath == null ? "" : contextPath;
        int qIdx = fullUriWithOptionalQuery.indexOf('?');
        String uri = qIdx >= 0 ? fullUriWithOptionalQuery.substring(0, qIdx) : fullUriWithOptionalQuery;
        String query = qIdx >= 0 ? fullUriWithOptionalQuery.substring(qIdx + 1) : null;
        Map<String, String> queryParams = parseQuery(query);
        Cookie[] parsedCookies = parseCookies(lowerHeaders.get("cookie"));
        byte[] bodyBytes = body == null ? new byte[0] : body.getBytes(StandardCharsets.UTF_8);

        return (HttpServletRequest) Proxy.newProxyInstance(
                ServletTestHarness.class.getClassLoader(),
                new Class<?>[]{HttpServletRequest.class},
                (proxy, m, args) -> switch (m.getName()) {
                    case "getMethod" -> method;
                    case "getContextPath" -> cleanContext;
                    case "getRequestURI" -> uri;
                    case "getQueryString" -> query;
                    case "getParameter" -> queryParams.get(args[0]);
                    case "getCookies" -> parsedCookies;
                    case "getProtocol" -> "HTTP/1.1";
                    case "isSecure" -> secure;
                    case "getRemoteAddr" -> remoteAddr;
                    case "getServerName" -> serverName;
                    case "getHeader" -> lowerHeaders.get(((String) args[0]).toLowerCase());
                    case "getAttribute" -> attrs.get(args[0]);
                    case "setAttribute" -> {
                        attrs.put((String) args[0], args[1]);
                        yield null;
                    }
                    case "removeAttribute" -> {
                        attrs.remove(args[0]);
                        yield null;
                    }
                    case "getServletContext" -> servletContext;
                    case "getInputStream" -> new ByteArrayServletInputStream(bodyBytes);
                    default -> defaultReturn(m.getReturnType());
                }
        );
    }

    private static Map<String, String> parseQuery(String query) {
        if (query == null || query.isBlank()) {
            return Map.of();
        }
        Map<String, String> params = new LinkedHashMap<>();
        for (String pair : query.split("&")) {
            int eq = pair.indexOf('=');
            if (eq > 0) {
                String k = URLDecoder.decode(pair.substring(0, eq), StandardCharsets.UTF_8);
                String v = URLDecoder.decode(pair.substring(eq + 1), StandardCharsets.UTF_8);
                params.put(k, v);
            }
        }
        return params;
    }

    private static Cookie[] parseCookies(String cookieHeader) {
        if (cookieHeader == null || cookieHeader.isBlank()) {
            return null;
        }
        List<Cookie> cookies = new ArrayList<>();
        for (String part : cookieHeader.split(";")) {
            String trimmed = part.trim();
            int eq = trimmed.indexOf('=');
            if (eq > 0) {
                cookies.add(new Cookie(trimmed.substring(0, eq).trim(), trimmed.substring(eq + 1).trim()));
            }
        }
        return cookies.isEmpty() ? null : cookies.toArray(new Cookie[0]);
    }

    public static ResponseCapture stubResponse() {
        return new ResponseCapture();
    }

    public static final class ResponseCapture {
        private int status = 200;
        private String contentType;
        private String characterEncoding = "UTF-8";
        private boolean committed;
        private final Map<String, List<String>> headers = new LinkedHashMap<>();
        private final StringWriter bodyWriter = new StringWriter();
        private final PrintWriter printWriter = new PrintWriter(bodyWriter, true);
        private final HttpServletResponse proxy;

        ResponseCapture() {
            this.proxy = (HttpServletResponse) Proxy.newProxyInstance(
                    ServletTestHarness.class.getClassLoader(),
                    new Class<?>[]{HttpServletResponse.class},
                    (p, method, args) -> switch (method.getName()) {
                        case "setStatus" -> {
                            status = (Integer) args[0];
                            yield null;
                        }
                        case "getStatus" -> status;
                        case "setContentType" -> {
                            contentType = (String) args[0];
                            yield null;
                        }
                        case "getContentType" -> contentType;
                        case "setCharacterEncoding" -> {
                            characterEncoding = (String) args[0];
                            yield null;
                        }
                        case "getCharacterEncoding" -> characterEncoding;
                        case "setHeader" -> {
                            List<String> list = new ArrayList<>();
                            list.add((String) args[1]);
                            headers.put((String) args[0], list);
                            yield null;
                        }
                        case "addHeader" -> {
                            headers.computeIfAbsent((String) args[0], k -> new ArrayList<>())
                                    .add((String) args[1]);
                            yield null;
                        }
                        case "getHeader" -> {
                            List<String> list = headers.get(args[0]);
                            yield list != null && !list.isEmpty() ? list.get(0) : null;
                        }
                        case "getHeaders" -> {
                            List<String> list = headers.get(args[0]);
                            yield list == null ? Collections.emptyList() : Collections.unmodifiableList(list);
                        }
                        case "isCommitted" -> committed;
                        case "getWriter" -> {
                            committed = true;
                            yield printWriter;
                        }
                        default -> defaultReturn(method.getReturnType());
                    }
            );
        }

        public HttpServletResponse response() {
            return proxy;
        }

        public int status() {
            return status;
        }

        public String header(String name) {
            List<String> list = headers.get(name);
            return list != null && !list.isEmpty() ? list.get(0) : null;
        }

        public List<String> headers(String name) {
            return headers.getOrDefault(name, List.of());
        }

        public String body() {
            printWriter.flush();
            return bodyWriter.toString();
        }
    }

    private static Object defaultReturn(Class<?> type) {
        if (!type.isPrimitive()) {
            return null;
        }
        if (type == boolean.class) return false;
        if (type == int.class) return 0;
        if (type == long.class) return 0L;
        if (type == double.class) return 0.0;
        if (type == float.class) return 0.0f;
        if (type == short.class) return (short) 0;
        if (type == byte.class) return (byte) 0;
        if (type == char.class) return '\0';
        return null;
    }

    private static final class ByteArrayServletInputStream extends ServletInputStream {
        private final ByteArrayInputStream delegate;

        ByteArrayServletInputStream(byte[] data) {
            this.delegate = new ByteArrayInputStream(data);
        }

        @Override
        public boolean isFinished() {
            return delegate.available() == 0;
        }

        @Override
        public boolean isReady() {
            return true;
        }

        @Override
        public void setReadListener(ReadListener readListener) {
        }

        @Override
        public int read() {
            return delegate.read();
        }
    }
}

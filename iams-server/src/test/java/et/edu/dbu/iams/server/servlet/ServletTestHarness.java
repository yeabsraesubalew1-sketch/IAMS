package et.edu.dbu.iams.server.servlet;

import jakarta.servlet.ReadListener;
import jakarta.servlet.ServletContext;
import jakarta.servlet.ServletInputStream;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;

import java.io.ByteArrayInputStream;
import java.io.PrintWriter;
import java.io.StringWriter;
import java.lang.reflect.Proxy;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.LinkedHashMap;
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
        Map<String, Object> attrs = new HashMap<>();
        Map<String, String> lowerHeaders = new HashMap<>();
        if (headers != null) {
            headers.forEach((k, v) -> lowerHeaders.put(k.toLowerCase(), v));
        }
        byte[] bodyBytes = body == null ? new byte[0] : body.getBytes(StandardCharsets.UTF_8);

        return (HttpServletRequest) Proxy.newProxyInstance(
                ServletTestHarness.class.getClassLoader(),
                new Class<?>[]{HttpServletRequest.class},
                (proxy, m, args) -> switch (m.getName()) {
                    case "getMethod" -> method;
                    case "getRequestURI" -> uri;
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

    public static ResponseCapture stubResponse() {
        return new ResponseCapture();
    }

    public static final class ResponseCapture {
        private int status = 200;
        private String contentType;
        private String characterEncoding = "UTF-8";
        private boolean committed;
        private final Map<String, String> headers = new LinkedHashMap<>();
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
                        case "setHeader", "addHeader" -> {
                            headers.put((String) args[0], (String) args[1]);
                            yield null;
                        }
                        case "getHeader" -> headers.get(args[0]);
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
            return headers.get(name);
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

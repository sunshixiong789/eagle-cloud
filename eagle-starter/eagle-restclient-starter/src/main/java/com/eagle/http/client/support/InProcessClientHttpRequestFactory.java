package com.eagle.http.client.support;

import com.eagle.common.tenant.TenantContext;
import com.eagle.common.tenant.TenantContextHolder;
import com.eagle.common.tenant.TenantIdValidator;
import com.eagle.common.tenant.TenantRuntime;
import jakarta.servlet.DispatcherType;
import jakarta.servlet.ReadListener;
import jakarta.servlet.ServletContext;
import jakarta.servlet.ServletException;
import jakarta.servlet.ServletInputStream;
import jakarta.servlet.ServletOutputStream;
import jakarta.servlet.WriteListener;
import jakarta.servlet.http.HttpServletMapping;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.servlet.http.MappingMatch;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.HttpStatusCode;
import org.springframework.http.client.AbstractClientHttpRequest;
import org.springframework.http.client.ClientHttpRequest;
import org.springframework.http.client.ClientHttpRequestFactory;
import org.springframework.http.client.ClientHttpResponse;
import org.springframework.security.core.context.SecurityContext;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.util.ClassUtils;
import org.springframework.web.context.request.RequestAttributes;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.servlet.DispatcherServlet;

import java.io.BufferedReader;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.io.OutputStreamWriter;
import java.io.PrintWriter;
import java.lang.reflect.Proxy;
import java.net.URI;
import java.net.URLDecoder;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Enumeration;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;

/**
 * 进程内 {@link ClientHttpRequestFactory} 实现：将命中本地聚合服务的同步 {@code RestClient}
 * 请求直接调度至当前容器的 {@link DispatcherServlet}，跳过网络、LoadBalancer 与端口环回。
 *
 * <p>调度期间自动隔离并恢复 {@link RequestContextHolder}、{@link TenantContextHolder} 与 {@link SecurityContextHolder}
 * （若类路径存在 Spring Security），确保外部用户态与租户上下文不会泄漏到内部接口且外层请求上下文不受污染。
 */
@RequiredArgsConstructor
public class InProcessClientHttpRequestFactory implements ClientHttpRequestFactory {

    private static final boolean SECURITY_PRESENT = ClassUtils.isPresent(
            "org.springframework.security.core.context.SecurityContextHolder",
            InProcessClientHttpRequestFactory.class.getClassLoader());

    private static final HttpServletMapping DEFAULT_SERVLET_MAPPING = (HttpServletMapping) Proxy.newProxyInstance(
            HttpServletMapping.class.getClassLoader(),
            new Class<?>[]{HttpServletMapping.class},
            (proxy, m, args) -> switch (m.getName()) {
                case "getMappingMatch" -> MappingMatch.DEFAULT;
                case "getMatchValue" -> "";
                case "getPattern" -> "/";
                case "getServletName" -> "dispatcherServlet";
                default -> null;
            });

    private final ObjectProvider<DispatcherServlet> dispatcherServletProvider;

    @Override
    public ClientHttpRequest createRequest(URI uri, HttpMethod httpMethod) {
        return new InProcessClientHttpRequest(uri, httpMethod);
    }

    private final class InProcessClientHttpRequest extends AbstractClientHttpRequest {

        private final URI uri;
        private final HttpMethod method;
        private final ByteArrayOutputStream bodyBuffer = new ByteArrayOutputStream();

        private InProcessClientHttpRequest(URI uri, HttpMethod method) {
            this.uri = uri;
            this.method = method;
        }

        @Override
        public HttpMethod getMethod() {
            return method;
        }

        @Override
        public URI getURI() {
            return uri;
        }

        @Override
        protected OutputStream getBodyInternal(HttpHeaders headers) {
            return bodyBuffer;
        }

        @Override
        protected ClientHttpResponse executeInternal(HttpHeaders headers) throws IOException {
            DispatcherServlet servlet = dispatcherServletProvider.getIfAvailable();
            if (servlet == null) {
                throw new IllegalStateException("DispatcherServlet is not available for in-process call: " + uri);
            }
            byte[] requestBody = bodyBuffer.toByteArray();
            InProcessResponseState responseState = new InProcessResponseState();
            ServletContext servletContext = servlet.getServletConfig() != null ? servlet.getServletContext() : null;
            HttpServletRequest servletRequest = createRequestProxy(servletContext, headers, requestBody);
            HttpServletResponse servletResponse = responseState.proxy();

            RequestAttributes previousAttrs = RequestContextHolder.getRequestAttributes();
            Object previousSecurity = SECURITY_PRESENT ? SecurityContextIsolator.clear() : null;
            TenantContext previousTenant = TenantContextHolder.capture();
            try {
                if (TenantRuntime.isEnabled()) {
                    // 先清空外层租户与 ignoreTenant 标记，避免未携带租户头的内部调用继承外层上下文。
                    TenantContextHolder.clear();
                    String headerTenant = headers.getFirst(TenantRuntime.getHeaderName());
                    if (headerTenant != null && TenantIdValidator.isValid(headerTenant)) {
                        TenantContextHolder.setTenantId(headerTenant);
                    }
                }
                servlet.service(servletRequest, servletResponse);
                responseState.flushWriter();
            } catch (ServletException ex) {
                if (ex.getCause() instanceof IOException ioEx) {
                    throw ioEx;
                }
                throw new IOException("In-process request dispatch failed: " + uri, ex);
            } finally {
                RequestContextHolder.setRequestAttributes(previousAttrs);
                if (SECURITY_PRESENT) {
                    SecurityContextIsolator.restore(previousSecurity);
                }
                TenantContextHolder.restore(previousTenant);
            }
            return responseState.toClientHttpResponse();
        }

        private HttpServletRequest createRequestProxy(@Nullable ServletContext servletContext,
                                                      HttpHeaders headers,
                                                      byte[] body) {
            String path = uri.getRawPath() == null || uri.getRawPath().isEmpty() ? "/" : uri.getRawPath();
            String query = uri.getRawQuery();
            Map<String, String[]> params = parseQueryParameters(query);
            Map<String, List<String>> lowerHeaders = toLowerCaseHeaders(headers);
            Map<String, Object> attributes = new LinkedHashMap<>();

            return (HttpServletRequest) Proxy.newProxyInstance(
                    HttpServletRequest.class.getClassLoader(),
                    new Class<?>[]{HttpServletRequest.class},
                    (proxy, m, args) -> switch (m.getName()) {
                        case "getMethod" -> method.name();
                        case "getRequestURI", "getServletPath" -> path;
                        case "getContextPath" -> "";
                        case "getPathInfo", "getSession", "getCookies", "getUserPrincipal",
                                "getAuthType", "getRemoteUser" -> null;
                        case "getQueryString" -> query;
                        case "getRequestURL" -> new StringBuffer(uri.toString());
                        case "getScheme" -> uri.getScheme() != null ? uri.getScheme() : "http";
                        case "getServerName" -> uri.getHost() != null ? uri.getHost() : "localhost";
                        case "getServerPort" -> uri.getPort() > 0 ? uri.getPort() : 80;
                        case "getProtocol" -> "HTTP/1.1";
                        case "getRemoteAddr", "getRemoteHost" -> "127.0.0.1";
                        case "getDispatcherType" -> DispatcherType.REQUEST;
                        case "getHttpServletMapping" -> DEFAULT_SERVLET_MAPPING;
                        case "getServletContext" -> servletContext;
                        case "getLocale" -> Locale.getDefault();
                        case "getLocales" -> Collections.enumeration(List.of(Locale.getDefault()));
                        case "getContentType" -> firstHeader(lowerHeaders, HttpHeaders.CONTENT_TYPE);
                        case "getCharacterEncoding" -> StandardCharsets.UTF_8.name();
                        case "getContentLength" -> body.length;
                        case "getContentLengthLong" -> (long) body.length;
                        case "getInputStream" -> new ByteArrayServletInputStream(body);
                        case "getReader" -> new BufferedReader(
                                new InputStreamReader(new ByteArrayInputStream(body), StandardCharsets.UTF_8));
                        case "getHeader" -> firstHeader(lowerHeaders, (String) args[0]);
                        case "getHeaders" -> {
                            List<String> values = lowerHeaders.get(((String) args[0]).toLowerCase(Locale.ROOT));
                            yield values != null ? Collections.enumeration(values) : Collections.emptyEnumeration();
                        }
                        case "getHeaderNames" -> Collections.enumeration(new ArrayList<>(headers.headerNames()));
                        case "getParameter" -> {
                            String[] values = params.get((String) args[0]);
                            yield values != null && values.length > 0 ? values[0] : null;
                        }
                        case "getParameterValues" -> params.get((String) args[0]);
                        case "getParameterNames" -> Collections.enumeration(params.keySet());
                        case "getParameterMap" -> Collections.unmodifiableMap(params);
                        case "getAttribute" -> attributes.get((String) args[0]);
                        case "getAttributeNames" -> Collections.enumeration(new ArrayList<>(attributes.keySet()));
                        case "setAttribute" -> {
                            if (args[1] == null) {
                                attributes.remove((String) args[0]);
                            } else {
                                attributes.put((String) args[0], args[1]);
                            }
                            yield null;
                        }
                        case "removeAttribute" -> {
                            attributes.remove((String) args[0]);
                            yield null;
                        }
                        case "getIntHeader" -> {
                            String v = firstHeader(lowerHeaders, (String) args[0]);
                            yield v != null ? Integer.parseInt(v) : -1;
                        }
                        default -> defaultReturnValue(m.getReturnType());
                    });
        }
    }

    private static Map<String, List<String>> toLowerCaseHeaders(HttpHeaders headers) {
        Map<String, List<String>> map = new LinkedHashMap<>();
        headers.forEach((name, values) -> map.put(name.toLowerCase(Locale.ROOT), values));
        return map;
    }

    private static @Nullable String firstHeader(Map<String, List<String>> lowerHeaders, String name) {
        List<String> values = lowerHeaders.get(name.toLowerCase(Locale.ROOT));
        return values == null || values.isEmpty() ? null : values.getFirst();
    }

    private static Map<String, String[]> parseQueryParameters(@Nullable String query) {
        if (query == null || query.isEmpty()) {
            return Map.of();
        }
        Map<String, List<String>> collected = new LinkedHashMap<>();
        for (String pair : query.split("&")) {
            if (pair.isEmpty()) {
                continue;
            }
            int eq = pair.indexOf('=');
            String name = urlDecode(eq >= 0 ? pair.substring(0, eq) : pair);
            String value = eq >= 0 ? urlDecode(pair.substring(eq + 1)) : "";
            collected.computeIfAbsent(name, k -> new ArrayList<>()).add(value);
        }
        Map<String, String[]> result = new LinkedHashMap<>();
        collected.forEach((k, v) -> result.put(k, v.toArray(String[]::new)));
        return result;
    }

    private static String urlDecode(String raw) {
        return URLDecoder.decode(raw, StandardCharsets.UTF_8);
    }

    private static @Nullable Object defaultReturnValue(Class<?> returnType) {
        if (returnType == boolean.class) {
            return false;
        }
        if (returnType == int.class) {
            return 0;
        }
        if (returnType == long.class) {
            return 0L;
        }
        return null;
    }

    private static final class InProcessResponseState {

        private final HttpHeaders headers = new HttpHeaders();
        private final ByteArrayOutputStream body = new ByteArrayOutputStream();
        private int status = HttpStatus.OK.value();
        private String characterEncoding = StandardCharsets.UTF_8.name();
        private Locale locale = Locale.getDefault();
        private boolean committed;
        private @Nullable PrintWriter writer;

        private HttpServletResponse proxy() {
            return (HttpServletResponse) Proxy.newProxyInstance(
                    HttpServletResponse.class.getClassLoader(),
                    new Class<?>[]{HttpServletResponse.class},
                    (proxy, m, args) -> switch (m.getName()) {
                        case "setStatus" -> {
                            this.status = (Integer) args[0];
                            yield null;
                        }
                        case "getStatus" -> this.status;
                        case "sendError" -> {
                            this.status = (Integer) args[0];
                            this.committed = true;
                            yield null;
                        }
                        case "setContentType" -> {
                            if (args[0] != null) {
                                headers.set(HttpHeaders.CONTENT_TYPE, (String) args[0]);
                            }
                            yield null;
                        }
                        case "getContentType" -> headers.getFirst(HttpHeaders.CONTENT_TYPE);
                        case "setCharacterEncoding" -> {
                            if (args[0] != null) {
                                this.characterEncoding = (String) args[0];
                            }
                            yield null;
                        }
                        case "getCharacterEncoding" -> this.characterEncoding;
                        case "setContentLength" -> {
                            headers.setContentLength((Integer) args[0]);
                            yield null;
                        }
                        case "setContentLengthLong" -> {
                            headers.setContentLength((Long) args[0]);
                            yield null;
                        }
                        case "setHeader", "setIntHeader" -> {
                            if (args[1] != null) {
                                headers.set((String) args[0], String.valueOf(args[1]));
                            }
                            yield null;
                        }
                        case "addHeader", "addIntHeader" -> {
                            if (args[1] != null) {
                                headers.add((String) args[0], String.valueOf(args[1]));
                            }
                            yield null;
                        }
                        case "getHeader" -> headers.getFirst((String) args[0]);
                        case "getHeaders" -> {
                            List<String> values = headers.get((String) args[0]);
                            yield values != null ? values : List.of();
                        }
                        case "getHeaderNames" -> headers.headerNames();
                        case "containsHeader" -> headers.containsHeader((String) args[0]);
                        case "getOutputStream" -> new ByteArrayServletOutputStream(body);
                        case "getWriter" -> {
                            if (writer == null) {
                                Charset cs = Charset.forName(characterEncoding);
                                writer = new PrintWriter(new OutputStreamWriter(body, cs), true);
                            }
                            yield writer;
                        }
                        case "flushBuffer" -> {
                            flushWriter();
                            this.committed = true;
                            yield null;
                        }
                        case "isCommitted" -> this.committed;
                        case "resetBuffer" -> {
                            body.reset();
                            yield null;
                        }
                        case "reset" -> {
                            body.reset();
                            headers.clear();
                            this.status = HttpStatus.OK.value();
                            yield null;
                        }
                        case "setLocale" -> {
                            if (args[0] != null) {
                                this.locale = (Locale) args[0];
                            }
                            yield null;
                        }
                        case "getLocale" -> this.locale;
                        case "encodeURL", "encodeRedirectURL" -> args[0];
                        default -> defaultReturnValue(m.getReturnType());
                    });
        }

        private void flushWriter() {
            if (writer != null) {
                writer.flush();
            }
        }

        private ClientHttpResponse toClientHttpResponse() {
            HttpStatusCode statusCode = HttpStatusCode.valueOf(status);
            HttpHeaders copy = new HttpHeaders();
            copy.putAll(headers);
            byte[] responseBytes = body.toByteArray();
            return new InProcessClientHttpResponse(statusCode, copy, responseBytes);
        }
    }

    private static final class InProcessClientHttpResponse implements ClientHttpResponse {

        private final HttpStatusCode statusCode;
        private final HttpHeaders headers;
        private final ByteArrayInputStream bodyStream;

        private InProcessClientHttpResponse(HttpStatusCode statusCode, HttpHeaders headers, byte[] bodyBytes) {
            this.statusCode = statusCode;
            this.headers = headers;
            this.bodyStream = new ByteArrayInputStream(bodyBytes);
        }

        @Override
        public HttpStatusCode getStatusCode() {
            return statusCode;
        }

        @Override
        public String getStatusText() {
            HttpStatus resolved = HttpStatus.resolve(statusCode.value());
            return resolved != null ? resolved.getReasonPhrase() : "";
        }

        @Override
        public HttpHeaders getHeaders() {
            return headers;
        }

        @Override
        public InputStream getBody() {
            return bodyStream;
        }

        @Override
        public void close() {
            // 内存字节流无需释放外部连接
        }
    }

    private static final class ByteArrayServletInputStream extends ServletInputStream {

        private final ByteArrayInputStream delegate;

        private ByteArrayServletInputStream(byte[] bytes) {
            this.delegate = new ByteArrayInputStream(bytes);
        }

        @Override
        public int read() {
            return delegate.read();
        }

        @Override
        public int read(byte[] b, int off, int len) {
            return delegate.read(b, off, len);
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
            // 同步进程内请求不使用 Servlet 异步读取监听
        }
    }

    private static final class ByteArrayServletOutputStream extends ServletOutputStream {

        private final ByteArrayOutputStream delegate;

        private ByteArrayServletOutputStream(ByteArrayOutputStream delegate) {
            this.delegate = delegate;
        }

        @Override
        public void write(int b) {
            delegate.write(b);
        }

        @Override
        public void write(byte[] b, int off, int len) {
            delegate.write(b, off, len);
        }

        @Override
        public boolean isReady() {
            return true;
        }

        @Override
        public void setWriteListener(WriteListener writeListener) {
            // 同步进程内响应不使用 Servlet 异步写入监听
        }
    }

    private static final class SecurityContextIsolator {

        private static SecurityContext clear() {
            SecurityContext previous = SecurityContextHolder.getContext();
            SecurityContextHolder.clearContext();
            return previous;
        }

        private static void restore(@Nullable Object previous) {
            if (previous instanceof SecurityContext context) {
                SecurityContextHolder.setContext(context);
            } else {
                SecurityContextHolder.clearContext();
            }
        }
    }
}

package com.eagle.http.client.support;

import com.eagle.common.exception.NotFoundException;
import com.eagle.common.http.HttpClientProperties;
import com.eagle.http.client.config.EagleOAuth2RestClientAutoConfiguration;
import com.eagle.http.client.config.EagleRestClientAutoConfiguration;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.http.converter.autoconfigure.HttpMessageConvertersAutoConfiguration;
import org.springframework.boot.jackson.autoconfigure.JacksonAutoConfiguration;
import org.springframework.boot.restclient.autoconfigure.RestClientAutoConfiguration;
import org.springframework.boot.test.context.runner.WebApplicationContextRunner;
import org.springframework.boot.webmvc.autoconfigure.DispatcherServletAutoConfiguration;
import org.springframework.boot.webmvc.autoconfigure.WebMvcAutoConfiguration;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockServletConfig;
import org.springframework.security.authentication.TestingAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.context.ConfigurableWebApplicationContext;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;
import org.springframework.web.service.annotation.GetExchange;
import org.springframework.web.service.annotation.PostExchange;
import org.springframework.web.servlet.DispatcherServlet;

import java.io.IOException;
import java.net.URI;
import java.util.Collections;
import java.util.List;
import java.util.Locale;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

@DisplayName("进程内 RestClient 直调")
class InProcessRestClientTest {

    @AfterEach
    void tearDown() {
        SecurityContextHolder.clearContext();
        RequestContextHolder.resetRequestAttributes();
    }

    @Test
    @DisplayName("eagle.http-client.in-process-all=true 时无需 OAuth2 客户端或 LoadBalancer 即可直调本地 DispatcherServlet")
    void shouldDispatchLoadBalancedCallsInProcessWithoutOAuth2OrLoadBalancer() {
        new WebApplicationContextRunner()
                .withConfiguration(AutoConfigurations.of(
                        JacksonAutoConfiguration.class,
                        HttpMessageConvertersAutoConfiguration.class,
                        WebMvcAutoConfiguration.class,
                        DispatcherServletAutoConfiguration.class,
                        RestClientAutoConfiguration.class,
                        EagleRestClientAutoConfiguration.class,
                        EagleOAuth2RestClientAutoConfiguration.class))
                .withBean(SampleInternalController.class)
                .withPropertyValues("eagle.http-client.in-process-all=true")
                .run(context -> {
                    assertThat(context).hasNotFailed();
                    DispatcherServlet servlet = context.getBean(DispatcherServlet.class);
                    if (servlet.getServletConfig() == null) {
                        servlet.init(new MockServletConfig(context.getServletContext()));
                    }

                    // 模拟外层用户请求态
                    MockHttpServletRequest inbound = new MockHttpServletRequest("GET", "/outer");
                    inbound.addHeader(HttpHeaders.AUTHORIZATION, "Bearer external-user-jwt");
                    inbound.addHeader("X-Request-Id", "req-in-process-1");
                    RequestContextHolder.setRequestAttributes(new ServletRequestAttributes(inbound));
                    SecurityContextHolder.getContext().setAuthentication(
                            new TestingAuthenticationToken("outer-user", null, "ROLE_user"));

                    EagleOAuth2RestServiceClientFactory oauth2Factory =
                            context.getBean(EagleOAuth2RestServiceClientFactory.class);
                    SampleClient client = oauth2Factory.createLoadBalancedClient(
                            SampleClient.class, "system", "auth-to-system");

                    EchoResult getResult = client.findById(42L, "hello world");
                    assertThat(getResult.id()).isEqualTo(42L);
                    assertThat(getResult.query()).isEqualTo("hello world");
                    assertThat(getResult.requestId()).isEqualTo("req-in-process-1");
                    assertThat(getResult.authHeader()).isNull();
                    assertThat(getResult.principalInTarget()).isEqualTo("NONE");

                    // 外层 SecurityContext 与 RequestContext 必须完整恢复
                    assertThat(SecurityContextHolder.getContext().getAuthentication().getName())
                            .isEqualTo("outer-user");
                    assertThat(((ServletRequestAttributes) RequestContextHolder.currentRequestAttributes())
                            .getRequest().getHeader("X-Request-Id")).isEqualTo("req-in-process-1");

                    EchoResult postResult = client.create(new CreatePayload("eagle"));
                    assertThat(postResult.query()).isEqualTo("eagle");

                    ResponseEntity<Void> empty = client.noContent();
                    assertThat(empty.getStatusCode()).isEqualTo(HttpStatus.NO_CONTENT);

                    assertThatThrownBy(client::notFound).isInstanceOf(NotFoundException.class);
                });
    }

    @Test
    @DisplayName("按 serviceId 精准匹配进程内白名单，未命中时继续走 LoadBalancer")
    void shouldRouteOnlyConfiguredInProcessServices() {
        HttpClientProperties props = new HttpClientProperties();
        props.setInProcessServices(List.of("http://System"));

        assertThat(props.isInProcessService("system")).isTrue();
        assertThat(props.isInProcessService("http://SYSTEM/path")).isTrue();
        assertThat(props.isInProcessService("order")).isFalse();
    }

    @Test
    @DisplayName("DispatcherServlet 缺失时明确抛异常，并覆盖请求/响应代理辅助方法")
    @SuppressWarnings("unchecked")
    void shouldFailClearlyWhenDispatcherServletIsMissingAndCoverServletMethods() throws Exception {
        ObjectProvider<DispatcherServlet> missing = mock(ObjectProvider.class);
        when(missing.getIfAvailable()).thenReturn(null);
        InProcessClientHttpRequestFactory missingFactory = new InProcessClientHttpRequestFactory(missing);
        var missingReq = missingFactory.createRequest(URI.create("http://localhost/ping"), HttpMethod.GET);
        assertThat(missingReq.getMethod()).isEqualTo(HttpMethod.GET);
        assertThat(missingReq.getURI()).isEqualTo(URI.create("http://localhost/ping"));
        assertThatThrownBy(missingReq::execute)
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("DispatcherServlet is not available");

        DispatcherServlet customServlet = new DispatcherServlet((ConfigurableWebApplicationContext) null) {
            @Override
            public void service(jakarta.servlet.ServletRequest req, jakarta.servlet.ServletResponse res) {
                HttpServletRequest httpReq = (HttpServletRequest) req;
                HttpServletResponse httpRes = (HttpServletResponse) res;
                assertThat(httpReq.getScheme()).isEqualTo("http");
                assertThat(httpReq.getServerName()).isEqualTo("localhost");
                assertThat(httpReq.getServerPort()).isEqualTo(80);
                assertThat(httpReq.getProtocol()).isEqualTo("HTTP/1.1");
                assertThat(httpReq.getRemoteAddr()).isEqualTo("127.0.0.1");
                assertThat(httpReq.getContextPath()).isEmpty();
                assertThat(httpReq.getPathInfo()).isNull();
                assertThat(httpReq.getSession()).isNull();
                assertThat(httpReq.isAsyncStarted()).isFalse();
                assertThat(httpReq.getLocale()).isNotNull();
                assertThat(httpReq.getContentType()).isNull();
                assertThat(httpReq.getCharacterEncoding()).isEqualTo("UTF-8");
                assertThat(httpReq.getContentLength()).isEqualTo(4);
                assertThat(httpReq.getRequestURL().toString()).contains("/items");
                assertThat(httpReq.getLocales().hasMoreElements()).isTrue();
                assertThat(httpReq.getContentLengthLong()).isEqualTo(4L);
                assertThat(httpReq.getParameter("tag")).isEqualTo("a");
                assertThat(httpReq.getParameter("missing")).isNull();
                assertThat(httpReq.getParameterValues("tag")).containsExactly("a", "b");
                assertThat(Collections.list(httpReq.getParameterNames())).containsExactly("tag");
                assertThat(httpReq.getParameterMap()).containsKey("tag");
                assertThat(Collections.list(httpReq.getHeaderNames())).contains("X-Num");
                assertThat(Collections.list(httpReq.getHeaders("X-Num"))).containsExactly("7");
                assertThat(Collections.list(httpReq.getHeaders("X-Missing"))).isEmpty();
                assertThat(httpReq.getIntHeader("X-Num")).isEqualTo(7);
                assertThat(httpReq.getIntHeader("X-Missing")).isEqualTo(-1);
                httpReq.setAttribute("k", "v");
                assertThat(Collections.list(httpReq.getAttributeNames())).containsExactly("k");
                assertThat(httpReq.getAttribute("k")).isEqualTo("v");
                httpReq.setAttribute("k", null);
                assertThat(httpReq.getAttribute("k")).isNull();
                httpReq.setAttribute("k2", "v2");
                httpReq.removeAttribute("k2");

                try {
                    var in = httpReq.getInputStream();
                    assertThat(in.isReady()).isTrue();
                    assertThat(in.isFinished()).isFalse();
                    assertThat(in.read()).isEqualTo('b');
                    assertThat(httpReq.getReader().readLine()).isEqualTo("body");
                    httpRes.setStatus(201);
                    httpRes.setContentLength(9);
                    httpRes.setContentLengthLong(9L);
                    httpRes.setLocale(Locale.US);
                    assertThat(httpRes.getLocale()).isEqualTo(Locale.US);
                    httpRes.setCharacterEncoding("UTF-8");
                    httpRes.setHeader("X-Test", "one");
                    httpRes.addHeader("X-Test", "two");
                    httpRes.setIntHeader("X-Count", 3);
                    httpRes.addIntHeader("X-Count", 4);
                    assertThat(httpRes.containsHeader("X-Test")).isTrue();
                    assertThat(httpRes.getHeader("X-Test")).isEqualTo("one");
                    assertThat(httpRes.getHeaders("X-Test")).containsExactly("one", "two");
                    assertThat(httpRes.getHeaderNames()).contains("X-Test", "X-Count");
                    assertThat(httpRes.encodeURL("/a")).isEqualTo("/a");
                    var out = httpRes.getOutputStream();
                    assertThat(out.isReady()).isTrue();
                    out.write('x');
                    httpRes.resetBuffer();
                    httpRes.reset();
                    httpRes.setStatus(201);
                    httpRes.setHeader("X-Test", "one");
                    httpRes.addHeader("X-Test", "two");
                    httpRes.getWriter().write("ok-writer");
                    httpRes.flushBuffer();
                    assertThat(httpRes.isCommitted()).isTrue();
                } catch (Exception e) {
                    throw new IllegalStateException(e);
                }
            }
        };
        ObjectProvider<DispatcherServlet> present = mock(ObjectProvider.class);
        when(present.getIfAvailable()).thenReturn(customServlet);
        InProcessClientHttpRequestFactory factory = new InProcessClientHttpRequestFactory(present);
        var req = factory.createRequest(URI.create("http://localhost/items?tag=a&tag=b"), HttpMethod.POST);
        req.getHeaders().add("X-Num", "7");
        req.getBody().write("body".getBytes());

        try (var resp = req.execute()) {
            assertThat(resp.getStatusCode()).isEqualTo(HttpStatus.CREATED);
            assertThat(resp.getStatusText()).isEqualTo("Created");
            assertThat(resp.getHeaders().get("X-Test")).containsExactly("one", "two");
            assertThat(resp.getBody().readAllBytes()).asString().isEqualTo("ok-writer");
        }

        // 覆盖 sendError 与 ServletException 异常包装路径
        DispatcherServlet errorServlet = new DispatcherServlet((ConfigurableWebApplicationContext) null) {
            @Override
            public void service(jakarta.servlet.ServletRequest req, jakarta.servlet.ServletResponse res)
                    throws ServletException {
                String path = ((HttpServletRequest) req).getRequestURI();
                if ("/io-fail".equals(path)) {
                    throw new ServletException(new IOException("inner io"));
                }
                if ("/servlet-fail".equals(path)) {
                    throw new ServletException("outer servlet");
                }
                try {
                    ((HttpServletResponse) res).sendError(502);
                } catch (IOException e) {
                    throw new ServletException(e);
                }
            }
        };
        ObjectProvider<DispatcherServlet> errProvider = mock(ObjectProvider.class);
        when(errProvider.getIfAvailable()).thenReturn(errorServlet);
        InProcessClientHttpRequestFactory errFactory = new InProcessClientHttpRequestFactory(errProvider);
        try (var errResp = errFactory.createRequest(URI.create("http://localhost/send-err"), HttpMethod.GET).execute()) {
            assertThat(errResp.getStatusCode()).isEqualTo(HttpStatus.BAD_GATEWAY);
        }
        assertThatThrownBy(() -> errFactory.createRequest(URI.create("http://localhost/io-fail"), HttpMethod.GET).execute())
                .isInstanceOf(IOException.class)
                .hasMessage("inner io");
        assertThatThrownBy(() -> errFactory.createRequest(URI.create("http://localhost/servlet-fail"), HttpMethod.GET).execute())
                .isInstanceOf(IOException.class)
                .hasMessageContaining("In-process request dispatch failed");
    }

    interface SampleClient {

        @GetExchange("/internal/echo/{id}")
        EchoResult findById(@PathVariable("id") Long id, @RequestParam("q") String q);

        @PostExchange("/internal/echo")
        EchoResult create(@RequestBody CreatePayload payload);

        @GetExchange("/internal/empty")
        ResponseEntity<Void> noContent();

        @GetExchange("/internal/missing")
        EchoResult notFound();
    }

    record CreatePayload(String name) {
    }

    record EchoResult(Long id, String query, String requestId, String authHeader, String principalInTarget) {
    }

    @RestController
    @RequestMapping("/internal")
    static class SampleInternalController {

        @GetMapping("/echo/{id}")
        EchoResult echo(@PathVariable("id") Long id,
                        @RequestParam("q") String q,
                        @RequestHeader(value = "X-Request-Id", required = false) String requestId,
                        @RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String authHeader) {
            var auth = SecurityContextHolder.getContext().getAuthentication();
            String principal = auth != null ? auth.getName() : "NONE";
            return new EchoResult(id, q, requestId, authHeader, principal);
        }

        @PostMapping("/echo")
        EchoResult create(@RequestBody CreatePayload payload) {
            return new EchoResult(1L, payload.name(), null, null, "NONE");
        }

        @GetMapping("/empty")
        @ResponseStatus(HttpStatus.NO_CONTENT)
        void empty() {
        }

        @GetMapping("/missing")
        @ResponseStatus(HttpStatus.NOT_FOUND)
        String missing() {
            return "{\"status\":404,\"message\":\"not found\",\"errorCode\":10404}";
        }
    }
}

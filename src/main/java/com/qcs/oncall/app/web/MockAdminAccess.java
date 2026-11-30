package com.qcs.oncall.app.web;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.ReadListener;
import jakarta.servlet.ServletInputStream;
import jakarta.servlet.http.HttpServletRequestWrapper;
import java.io.ByteArrayInputStream;
import java.util.Set;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.util.UUID;
import org.springframework.web.filter.OncePerRequestFilter;

/** Local fixture for one explicitly configured administrator. */
final class MockAdminAccess extends OncePerRequestFilter {
    static final String ACTOR = "oncall.mockAdmin.actor";
    static final String REQUEST_ID = "oncall.mockAdmin.requestId";

    record Actor(String id, String environment) {
        void requireEnvironment(String target) {
            if (!environment.equals("*") && !environment.equals(target)) throw new AdminRequestException(403, "FORBIDDEN");
        }

        void requireGlobal() {
            requireEnvironment("*");
        }
    }

    private static final int MAX_BODY = 32_768;
    private static final Set<String> MUTATIONS = Set.of("POST", "PUT", "PATCH");
    private final MockAdminIdentity identity;

    MockAdminAccess(MockAdminIdentity identity) {
        this.identity = identity;
    }

    @Override
    protected boolean shouldNotFilter(HttpServletRequest request) {
        return request.getRequestURI().equals(request.getContextPath()
                + com.qcs.oncall.app.ingress.MockSlackIngress.PATH);
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        String requestId = UUID.randomUUID().toString();
        response.setHeader("X-Request-Id", requestId);
        response.setHeader("Cache-Control", "no-store");
        var value = request.getHeader("Authorization");
        if (value == null || !value.startsWith("Bearer ") || !identity.matches(value.substring(7))) {
            response.setStatus(401);
            response.setHeader("WWW-Authenticate", "Bearer");
            response.setContentType("application/json");
            response.getWriter().write("""
                    {"code":"UNAUTHENTICATED","message":"Administrator authentication required","requestId":"%s","fieldErrors":{}}
                    """.formatted(requestId));
            return;
        }
        request.setAttribute(ACTOR, identity.actor());
        request.setAttribute(REQUEST_ID, requestId);
        if (!MUTATIONS.contains(request.getMethod())) {
            chain.doFilter(request, response);
            return;
        }
        if (request.getContentLengthLong() > MAX_BODY) {
            tooLarge(response, requestId);
            return;
        }
        var body = request.getInputStream().readNBytes(MAX_BODY + 1);
        if (body.length > MAX_BODY) {
            tooLarge(response, requestId);
            return;
        }
        chain.doFilter(new BufferedRequest(request, body), response);
    }

    private static void tooLarge(HttpServletResponse response, String requestId) throws IOException {
        response.setStatus(413);
        response.setContentType("application/json");
        response.getWriter().write("""
                {"code":"PAYLOAD_TOO_LARGE","message":"Maximum request body is 32 KiB","requestId":"%s","fieldErrors":{}}
                """.formatted(requestId));
    }

    private static final class BufferedRequest extends HttpServletRequestWrapper {
        private final byte[] body;

        private BufferedRequest(HttpServletRequest request, byte[] body) {
            super(request);
            this.body = body;
        }

        @Override
        public ServletInputStream getInputStream() {
            var input = new ByteArrayInputStream(body);
            return new ServletInputStream() {
                @Override public int read() { return input.read(); }
                @Override public int read(byte[] bytes, int offset, int length) { return input.read(bytes, offset, length); }
                @Override public boolean isFinished() { return input.available() == 0; }
                @Override public boolean isReady() { return true; }
                @Override public void setReadListener(ReadListener listener) {
                    throw new UnsupportedOperationException("Asynchronous request bodies are unsupported");
                }
            };
        }
    }
}

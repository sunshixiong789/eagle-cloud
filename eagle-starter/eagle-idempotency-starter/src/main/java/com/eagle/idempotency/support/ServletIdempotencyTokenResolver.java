package com.eagle.idempotency.support;

import jakarta.servlet.http.HttpServletRequest;
import lombok.RequiredArgsConstructor;

/**
 * Servlet request based idempotency token resolver.
 *
 * @author eagle
 */
@RequiredArgsConstructor
public class ServletIdempotencyTokenResolver implements IdempotencyTokenResolver {

    private final HttpServletRequest request;

    @Override
    public @org.jspecify.annotations.Nullable String resolveSubject() {
        var principal = request.getUserPrincipal();
        return principal == null ? null : principal.getName();
    }

    @Override
    public @org.jspecify.annotations.Nullable String resolveToken(String headerName) {
        return request.getHeader(headerName);
    }
}

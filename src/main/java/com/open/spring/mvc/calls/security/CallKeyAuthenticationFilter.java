package com.open.spring.mvc.calls.security;

import java.io.IOException;
import java.util.List;
import java.util.Optional;
import java.util.function.Supplier;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.MediaType;
import org.springframework.lang.NonNull;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContext;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.filter.OncePerRequestFilter;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;

/**
 * Turns a valid key on a key route (CallKeyRoute) into that route's role, so the security rules can let
 * a paired TV, a guest or the caption bot in without a login. It runs only on the routes' exact paths:
 * there a wrong key is refused at once with the route's reason (401), a feature that is off answers its
 * 404, and a request with no key goes on to the rules, which refuse it. Keys are never logged.
 *
 * SecurityConfig makes it and places it before the login filter; it is no @Component, so Spring Boot
 * doesn't also run it on every request.
 */
public class CallKeyAuthenticationFilter extends OncePerRequestFilter {

    private static final Logger logger = LoggerFactory.getLogger(CallKeyAuthenticationFilter.class);

    private final Supplier<List<CallKeyRoute>> routes;

    public CallKeyAuthenticationFilter(Supplier<List<CallKeyRoute>> routes) {
        this.routes = routes;
    }

    @Override
    protected boolean shouldNotFilter(@NonNull HttpServletRequest request) {
        return routeFor(request).isEmpty();
    }

    @Override
    protected void doFilterInternal(@NonNull HttpServletRequest request, @NonNull HttpServletResponse response,
            @NonNull FilterChain chain) throws ServletException, IOException {
        Optional<CallKeyRoute> found = routeFor(request);
        if (found.isEmpty()) {
            chain.doFilter(request, response);
            return;
        }
        CallKeyRoute route = found.get();
        Optional<String> off = route.disabledReason();
        if (off.isPresent()) {
            refuse(response, HttpServletResponse.SC_NOT_FOUND, off.get());
            return;
        }
        String value = request.getHeader(route.header());
        Optional<String> key = CallKeyRoute.BEARER.equals(route.header()) ? CallKeys.bearer(value)
                : Optional.ofNullable(value).map(String::trim).filter(v -> !v.isEmpty());
        if (key.isEmpty()) {
            chain.doFilter(request, response); // no key: the security rules refuse it
            return;
        }
        Optional<String> principal;
        try {
            principal = route.principalFor(key.get());
        } catch (RuntimeException e) {
            logger.warn("A {} key could not be checked: {}", route.role(), e.getClass().getSimpleName());
            refuse(response, HttpServletResponse.SC_SERVICE_UNAVAILABLE, "CALLS_UNAVAILABLE");
            return;
        }
        if (principal.isEmpty()) {
            logger.debug("A {} key was refused on {}", route.role(), request.getRequestURI());
            refuse(response, HttpServletResponse.SC_UNAUTHORIZED, route.refusedReason());
            return;
        }
        SecurityContext context = SecurityContextHolder.createEmptyContext();
        context.setAuthentication(UsernamePasswordAuthenticationToken.authenticated(principal.get(), null,
                List.of(new SimpleGrantedAuthority(route.role()))));
        SecurityContextHolder.setContext(context);
        chain.doFilter(request, response);
    }

    private Optional<CallKeyRoute> routeFor(HttpServletRequest request) {
        String path = request.getRequestURI();
        String context = request.getContextPath();
        if (path != null && context != null && !context.isEmpty() && path.startsWith(context)) {
            path = path.substring(context.length());
        }
        String exact = path;
        return routes.get().stream().filter(route -> route.paths().contains(exact)).findFirst();
    }

    private static void refuse(HttpServletResponse response, int status, String reason) throws IOException {
        response.setStatus(status);
        response.setContentType(MediaType.APPLICATION_JSON_VALUE);
        response.setCharacterEncoding("UTF-8");
        if (status == HttpServletResponse.SC_SERVICE_UNAVAILABLE) {
            response.setHeader("Retry-After", "30");
        }
        response.getWriter().write("{\"reason\":\"" + reason.replaceAll("[^A-Za-z0-9_]", "") + "\"}");
    }
}

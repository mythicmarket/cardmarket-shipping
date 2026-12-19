package com.mythicmarket.cardmarketshipping.config;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.jspecify.annotations.NonNull;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;
import java.util.Set;

/**
 * Servern lyssnar bara på den egna datorn, men webbsidor i webbläsaren når också hit. Filtret stoppar sidor som
 * pekar om ett eget domännamn hit (fel Host), och kräver programmets egen rubrik för allt som ändrar något.
 * En främmande sida kan inte sätta rubriken utan att webbläsaren först frågar, och då blir svaret nej.
 */
@Component
@Order(Ordered.HIGHEST_PRECEDENCE)
public class LocalOnlyFilter extends OncePerRequestFilter {

    public static final String APP_HEADER = "X-Cardmarket-Shipping";
    private static final Set<String> LOCAL_NAMES = Set.of("localhost", "127.0.0.1");

    @Override
    protected void doFilterInternal(@NonNull HttpServletRequest request, @NonNull HttpServletResponse response,
                                    @NonNull FilterChain chain) throws ServletException, IOException {
        boolean changesApp = request.getRequestURI().startsWith("/api/app/")
                && !"GET".equals(request.getMethod());
        if (!LOCAL_NAMES.contains(request.getServerName())
                || (changesApp && request.getHeader(APP_HEADER) == null)) {
            response.sendError(HttpServletResponse.SC_FORBIDDEN);
            return;
        }
        response.setHeader("X-Frame-Options", "DENY");
        response.setHeader("Content-Security-Policy", "default-src 'self'; img-src 'self' blob:; "
                + "frame-ancestors 'none'");
        chain.doFilter(request, response);
    }
}

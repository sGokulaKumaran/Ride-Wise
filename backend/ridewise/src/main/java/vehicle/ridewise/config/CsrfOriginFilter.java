package vehicle.ridewise.config;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.web.cors.CorsConfiguration;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;
import java.net.URI;
import java.util.Arrays;
import java.util.Set;

/**
 * CSRF protection for cookie-authenticated state-changing requests under /api/**.
 */
@Component
public class CsrfOriginFilter extends OncePerRequestFilter {

    private static final Set<String> MUTATING_METHODS = Set.of("POST", "PUT", "PATCH", "DELETE");

    private final CorsConfiguration corsConfig;

    public CsrfOriginFilter(AllowedOrigins allowedOrigins) {
        this.corsConfig = new CorsConfiguration();
        this.corsConfig.setAllowedOriginPatterns(Arrays.asList(allowedOrigins.forRest()));
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request,
                                    HttpServletResponse response,
                                    FilterChain filterChain) throws ServletException, IOException {
        String path = request.getRequestURI();
        if (!path.startsWith("/api/") || !MUTATING_METHODS.contains(request.getMethod().toUpperCase())) {
            filterChain.doFilter(request, response);
            return;
        }

        String origin = extractOrigin(request);
        if (origin != null) {
            if (isSameOrigin(request, origin) || corsConfig.checkOrigin(origin) != null) {
                filterChain.doFilter(request, response);
                return;
            }
            reject(response, "Forbidden origin");
            return;
        }

        String requestedWith = request.getHeader("X-Requested-With");
        if ("RideWise".equalsIgnoreCase(requestedWith)) {
            filterChain.doFilter(request, response);
            return;
        }

        reject(response, "Missing CSRF header");
    }

    private static String extractOrigin(HttpServletRequest request) {
        String origin = request.getHeader("Origin");
        if (origin != null && !origin.isBlank() && !"null".equalsIgnoreCase(origin.trim())) {
            return origin.trim();
        }
        String referer = request.getHeader("Referer");
        if (referer == null || referer.isBlank()) {
            return null;
        }
        try {
            URI uri = URI.create(referer.trim());
            if (uri.getScheme() == null || uri.getHost() == null) {
                return null;
            }
            int port = uri.getPort();
            return port > 0
                    ? uri.getScheme() + "://" + uri.getHost() + ":" + port
                    : uri.getScheme() + "://" + uri.getHost();
        } catch (Exception e) {
            return null;
        }
    }

    private static boolean isSameOrigin(HttpServletRequest request, String origin) {
        try {
            URI uri = URI.create(origin);
            String reqScheme = request.getScheme();
            String reqHost = request.getServerName();
            if (reqScheme == null || reqHost == null) return false;
            if (!reqScheme.equalsIgnoreCase(uri.getScheme()) || !reqHost.equalsIgnoreCase(uri.getHost())) {
                return false;
            }
            int reqPort = effectivePort(reqScheme, request.getServerPort());
            int originPort = effectivePort(uri.getScheme(), uri.getPort());
            return reqPort == originPort;
        } catch (Exception e) {
            return false;
        }
    }

    private static int effectivePort(String scheme, int port) {
        if (port > 0) return port;
        return "https".equalsIgnoreCase(scheme) ? 443 : 80;
    }

    private static void reject(HttpServletResponse response, String message) throws IOException {
        response.setStatus(HttpServletResponse.SC_FORBIDDEN);
        response.setContentType(MediaType.APPLICATION_JSON_VALUE);
        response.setCharacterEncoding("UTF-8");
        response.getWriter().write("{\"message\":\"" + message + "\",\"error\":\"" + message + "\"}");
    }
}

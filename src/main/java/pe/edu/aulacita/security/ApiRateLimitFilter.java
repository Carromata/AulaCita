package pe.edu.aulacita.security;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;
import java.time.Instant;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Límite de solicitudes por IP para la API REST. Complementa a
 * {@link LoginRateLimitFilter}, que solo cubre el formulario de acceso.
 * En producción, Render termina TLS y Spring Security aplica
 * forward-headers-strategy=framework, por lo que getRemoteAddr() refleja
 * la IP real del cliente.
 */
public class ApiRateLimitFilter extends OncePerRequestFilter {
    private static final int MAX_REQUESTS = 240;
    private static final long WINDOW_SECONDS = 60;
    private static final int MAX_TRACKED_KEYS = 50_000;

    private final ConcurrentHashMap<String, RequestWindow> windows = new ConcurrentHashMap<>();

    @Override
    protected boolean shouldNotFilter(HttpServletRequest request) {
        return !request.getServletPath().startsWith("/api/");
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response,
                                    FilterChain chain) throws ServletException, IOException {
        long now = Instant.now().getEpochSecond();
        String address = request.getRemoteAddr();
        RequestWindow current = windows.compute(address, (key, previous) ->
                previous == null || now - previous.startedAt >= WINDOW_SECONDS
                        ? new RequestWindow(now, 1)
                        : new RequestWindow(previous.startedAt, previous.count + 1));
        if (current.count > MAX_REQUESTS) {
            response.setStatus(429);
            response.setContentType("application/json");
            response.setCharacterEncoding("UTF-8");
            response.setHeader("Retry-After", String.valueOf(WINDOW_SECONDS));
            response.getWriter().write(
                    "{\"status\":429,\"message\":\"Demasiadas solicitudes. Intente nuevamente en un momento.\",\"details\":[]}");
            return;
        }
        chain.doFilter(request, response);
        if (windows.size() > MAX_TRACKED_KEYS) {
            windows.entrySet().removeIf(entry -> now - entry.getValue().startedAt >= WINDOW_SECONDS);
        }
    }

    private record RequestWindow(long startedAt, int count) {
    }
}

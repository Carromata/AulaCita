package pe.edu.aulacita.config;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.security.config.annotation.method.configuration.EnableMethodSecurity;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.authentication.AuthenticationProvider;
import org.springframework.security.authentication.dao.DaoAuthenticationProvider;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.AuthenticationEntryPoint;
import org.springframework.security.web.authentication.UsernamePasswordAuthenticationFilter;
import org.springframework.security.web.session.HttpSessionEventPublisher;
import org.springframework.security.web.csrf.CookieCsrfTokenRepository;
import org.springframework.security.web.csrf.CsrfTokenRequestAttributeHandler;
import org.springframework.http.HttpStatus;
import org.springframework.security.web.util.matcher.AntPathRequestMatcher;
import org.springframework.security.web.authentication.AuthenticationSuccessHandler;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.beans.factory.annotation.Value;
import pe.edu.aulacita.security.ApiRateLimitFilter;
import pe.edu.aulacita.security.LoginRateLimitFilter;
import pe.edu.aulacita.security.DatabaseUserDetailsService;

@Configuration
@EnableMethodSecurity
public class SecurityConfig {
    private final JdbcTemplate jdbcTemplate;

    public SecurityConfig(JdbcTemplate jdbcTemplate) {
        this.jdbcTemplate = jdbcTemplate;
    }

    @Bean
    SecurityFilterChain securityFilterChain(HttpSecurity http,
                                            AuthenticationProvider databaseAuthenticationProvider,
                                            @Value("${aulacita.cookie-secure:false}") boolean secureCookies) throws Exception {
        AuthenticationSuccessHandler loginSuccessHandler = (request, response, authentication) -> {
            jdbcTemplate.update("UPDATE dbo.Usuario SET UltimoAcceso = SYSUTCDATETIME() WHERE Correo = ?",
                    authentication.getName());
            response.sendRedirect(request.getContextPath() + "/panel");
        };
        AuthenticationEntryPoint apiAuthenticationEntryPoint = (request, response, exception) -> {
            response.setStatus(HttpStatus.UNAUTHORIZED.value());
            response.setContentType("application/json");
            response.setCharacterEncoding("UTF-8");
            response.getWriter().write("{\"status\":401,\"message\":\"Se requiere una sesión autenticada.\",\"details\":[]}");
        };
        CookieCsrfTokenRepository csrfRepository = CookieCsrfTokenRepository.withHttpOnlyFalse();
        csrfRepository.setCookieCustomizer(cookie -> cookie.secure(secureCookies).sameSite("Strict"));
        return http
                .authenticationProvider(databaseAuthenticationProvider)
                .authorizeHttpRequests(auth -> auth
                        .requestMatchers("/", "/sobre", "/verificar-alumno", "/css/**", "/js/**",
                                "/fonts/**", "/svg/**",
                                "/login", "/error", "/health",
                                "/recuperar-contrasena", "/restablecer-contrasena",
                                "/api/v1/auth/recuperar-contrasena", "/api/v1/auth/restablecer-contrasena",
                                "/media/institucion/**", "/api/v1/estudiantes/verificar", "/api/v1/institucion")
                        .permitAll()
                        .requestMatchers("/equipo", "/api/equipo/**")
                        .hasAnyRole("ADMINISTRADOR", "SUPERADMINISTRADOR")
                        .requestMatchers("/reportes", "/api/reportes/**", "/api/v1/reportes/**")
                        .hasAnyRole("ADMINISTRADOR", "SUPERADMINISTRADOR", "SECRETARIA", "DIRECTOR")
                        .requestMatchers("/gestion", "/api/gestion/**")
                        .hasAnyRole("ADMINISTRADOR", "SUPERADMINISTRADOR", "SECRETARIA")
                        .requestMatchers("/planificador", "/api/planificador/**")
                        .hasAnyRole("ADMINISTRADOR", "SUPERADMINISTRADOR", "SECRETARIA", "DOCENTE")
                        .requestMatchers("/mapa", "/mapa-2d", "/api/mapa-2d/**",
                                "/api/v1/mapa", "/api/v1/mapa/**")
                        .hasAnyRole("ADMINISTRADOR", "SUPERADMINISTRADOR", "SECRETARIA")
                        .requestMatchers("/seguimiento", "/api/seguimiento/**", "/api/v1/tareas/**")
                        .hasAnyRole("ADMINISTRADOR", "SUPERADMINISTRADOR", "SECRETARIA", "DOCENTE")
                        .requestMatchers("/calendario", "/api/calendario/**")
                        .hasAnyRole("ADMINISTRADOR", "SUPERADMINISTRADOR", "SECRETARIA", "DOCENTE", "APODERADO")
                        .requestMatchers("/citas", "/api/citas/**", "/api/v1/citas/**")
                        .hasAnyRole("ADMINISTRADOR", "SUPERADMINISTRADOR", "SECRETARIA", "DOCENTE", "APODERADO")
                        .requestMatchers("/api/v1/bloqueos/**")
                        .hasAnyRole("ADMINISTRADOR", "SUPERADMINISTRADOR", "SECRETARIA", "DOCENTE")
                        .requestMatchers("/api/v1/admin/**")
                        .hasAnyRole("ADMINISTRADOR", "SUPERADMINISTRADOR", "SECRETARIA")
                        .anyRequest().authenticated())
                .formLogin(form -> form
                        .loginPage("/login")
                        .successHandler(loginSuccessHandler)
                        .failureUrl("/login?error")
                        .permitAll())
                .logout(logout -> logout.logoutSuccessUrl("/").permitAll())
                .sessionManagement(session -> session
                        .sessionCreationPolicy(SessionCreationPolicy.IF_REQUIRED)
                        .sessionFixation(fixation -> fixation.migrateSession())
                        .maximumSessions(2))
                .headers(headers -> headers
                        .contentSecurityPolicy(csp -> csp.policyDirectives(
                                "default-src 'self'; "
                                        + "script-src 'self' 'unsafe-inline' https://cdn.jsdelivr.net; "
                                        + "style-src 'self' 'unsafe-inline' https://fonts.googleapis.com; "
                                        + "font-src 'self' data: https://fonts.gstatic.com; "
                                        + "img-src 'self' data: blob:; "
                                        + "connect-src 'self'; "
                                        + "object-src 'none'; "
                                        + "base-uri 'self'; "
                                        + "form-action 'self'; "
                                        + "frame-ancestors 'none'"))
                        .frameOptions(frame -> frame.deny())
                        .contentTypeOptions(contentType -> { })
                        .referrerPolicy(referrer -> referrer.policy(
                                org.springframework.security.web.header.writers.ReferrerPolicyHeaderWriter.ReferrerPolicy.STRICT_ORIGIN_WHEN_CROSS_ORIGIN))
                        .permissionsPolicy(permissions -> permissions.policy(
                                "camera=(), microphone=(), geolocation=(), payment=(), usb=()")))
                .csrf(csrf -> csrf
                        .csrfTokenRepository(csrfRepository)
                        .csrfTokenRequestHandler(new CsrfTokenRequestAttributeHandler()))
                .exceptionHandling(exceptions -> exceptions
                        .defaultAuthenticationEntryPointFor(apiAuthenticationEntryPoint,
                                new AntPathRequestMatcher("/api/**"))
                        .accessDeniedHandler((request, response, denied) -> {
                            if (request.getRequestURI().startsWith(request.getContextPath() + "/api/")) {
                                response.setStatus(HttpStatus.FORBIDDEN.value());
                                response.setContentType("application/json");
                                response.setCharacterEncoding("UTF-8");
                                response.getWriter().write("{\"status\":403,\"message\":\"No tiene permiso para esta operación.\",\"details\":[]}");
                            } else {
                                response.setStatus(HttpStatus.FORBIDDEN.value());
                                request.getRequestDispatcher("/acceso-denegado").forward(request, response);
                            }
                        }))
                .addFilterBefore(new LoginRateLimitFilter(), UsernamePasswordAuthenticationFilter.class)
                .addFilterBefore(new ApiRateLimitFilter(), UsernamePasswordAuthenticationFilter.class)
                .build();
    }

    @Bean
    PasswordEncoder passwordEncoder() {
        return new BCryptPasswordEncoder(12);
    }

    @Bean
    AuthenticationProvider databaseAuthenticationProvider(DatabaseUserDetailsService users,
                                                          PasswordEncoder passwordEncoder) {
        DaoAuthenticationProvider provider = new DaoAuthenticationProvider(users);
        provider.setPasswordEncoder(passwordEncoder);
        return provider;
    }

    @Bean
    HttpSessionEventPublisher httpSessionEventPublisher() {
        return new HttpSessionEventPublisher();
    }
}
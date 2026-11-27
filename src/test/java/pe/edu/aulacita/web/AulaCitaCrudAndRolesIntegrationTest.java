package pe.edu.aulacita.web;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors;
import org.springframework.security.core.userdetails.User;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.jdbc.core.ResultSetExtractor;
import pe.edu.aulacita.config.SecurityConfig;
import pe.edu.aulacita.dashboard.DashboardService;
import pe.edu.aulacita.security.AccountService;
import pe.edu.aulacita.security.DatabaseUserDetailsService;
import pe.edu.aulacita.security.PasswordRecoveryService;

import java.sql.ResultSet;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doAnswer;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.not;

@WebMvcTest(PageController.class)
@Import(SecurityConfig.class)
class AulaCitaCrudAndRolesIntegrationTest {
    private static final String[] MODULE_PAGES = {
            "/panel", "/planificador", "/mapa", "/calendario", "/citas",
            "/seguimiento", "/gestion", "/equipo", "/reportes"
    };

    @Autowired
    private MockMvc mvc;

    @Autowired
    private PasswordEncoder passwordEncoder;

    @MockBean
    private DashboardService dashboard;
    @MockBean
    private JdbcTemplate jdbc;
    @MockBean
    private AccountService accounts;
    @MockBean
    private PasswordRecoveryService passwordRecovery;
    @MockBean
    private DatabaseUserDetailsService userDetailsService;

    @org.junit.jupiter.api.BeforeEach
    void setUpDatabaseModelAttributes() throws Exception {
        doAnswer(invocation -> {
            String sql = invocation.getArgument(0);
            @SuppressWarnings("unchecked")
            ResultSetExtractor<Object> extractor = invocation.getArgument(1);
            ResultSet resultSet = org.mockito.Mockito.mock(ResultSet.class);
            org.mockito.Mockito.when(resultSet.next()).thenReturn(true);
            org.mockito.Mockito.when(resultSet.getString(1))
                    .thenReturn(sql.contains("InstitucionConfig") ? "AulaCita" : "Demo User");
            return extractor.extractData(resultSet);
        }).when(jdbc).query(anyString(), any(ResultSetExtractor.class), any(Object[].class));
    }

    @Test
    void administratorsCanOpenAllNineModules() throws Exception {
        assertPages("ADMINISTRADOR", MODULE_PAGES, 200);
        assertPages("SUPERADMINISTRADOR", MODULE_PAGES, 200);
    }

    @Test
    void loginAuthenticatesAccountsWithEachApplicationRole() throws Exception {
        String password = "test-password";
        for (String role : new String[]{"ADMINISTRADOR", "SECRETARIA", "DOCENTE", "APODERADO"}) {
            String email = role.toLowerCase(java.util.Locale.ROOT) + "@aulacita.demo";
            org.mockito.Mockito.when(userDetailsService.loadUserByUsername(email))
                    .thenReturn(User.withUsername(email).password(passwordEncoder.encode(password))
                            .roles(role).build());
            mvc.perform(post("/login").with(csrf())
                            .param("username", email).param("password", password))
                    .andExpect(status().is3xxRedirection())
                    .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.redirectedUrl("/panel"));
        }
    }

    @Test
    void secretaryCanOpenOperationalModulesButNotTeam() throws Exception {
        assertPages("SECRETARIA", new String[]{
                "/panel", "/planificador", "/mapa", "/calendario", "/citas",
                "/seguimiento", "/gestion", "/reportes"
        }, 200);
        assertPages("SECRETARIA", new String[]{"/equipo"}, 403);
    }

    @Test
    void teacherCanOpenOnlyOwnOperationalModules() throws Exception {
        assertPages("DOCENTE", new String[]{
                "/panel", "/planificador", "/calendario", "/citas", "/seguimiento"
        }, 200);
        assertPages("DOCENTE", new String[]{"/mapa", "/gestion", "/equipo", "/reportes"}, 403);
    }

    @Test
    void guardianCanOpenOnlySummaryAppointmentsAndCalendar() throws Exception {
        assertPages("APODERADO", new String[]{"/panel", "/citas", "/calendario"}, 200);
        assertPages("APODERADO", new String[]{
                "/planificador", "/mapa", "/seguimiento", "/gestion", "/equipo", "/reportes"
        }, 403);
    }

    @Test
    void guardianAndSecretaryCannotCallForbiddenModuleApis() throws Exception {
        assertPages("APODERADO", new String[]{
                "/api/planificador", "/api/mapa-2d", "/api/seguimiento",
                "/api/gestion", "/api/equipo", "/api/reportes"
        }, 403);
        assertPages("SECRETARIA", new String[]{"/api/equipo"}, 403);
    }

    @Test
    void javascriptAssetsAreAvailableWithoutAnAuthenticatedSession() throws Exception {
        mvc.perform(get("/js/mapa.js"))
                .andExpect(status().isOk())
                .andExpect(content().contentTypeCompatibleWith("text/javascript"));
    }

    @Test
    void topbarShowsOnlyRoleAllowedModules() throws Exception {
        mvc.perform(get("/panel").with(SecurityMockMvcRequestPostProcessors.user("guardian@aulacita.demo")
                        .roles("APODERADO")))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("href=\"/citas\"")))
                .andExpect(content().string(containsString("href=\"/calendario\"")))
                .andExpect(content().string(not(containsString("href=\"/planificador\""))))
                .andExpect(content().string(not(containsString("href=\"/seguimiento\""))))
                .andExpect(content().string(not(containsString("href=\"/equipo\""))));
        mvc.perform(get("/panel").with(SecurityMockMvcRequestPostProcessors.user("teacher@aulacita.demo")
                        .roles("DOCENTE")))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("href=\"/planificador\"")))
                .andExpect(content().string(containsString("href=\"/seguimiento\"")))
                .andExpect(content().string(not(containsString("href=\"/mapa-2d\""))))
                .andExpect(content().string(not(containsString("href=\"/gestion\""))))
                .andExpect(content().string(not(containsString("href=\"/reportes\""))));
    }

    private void assertPages(String role, String[] paths, int expectedStatus) throws Exception {
        for (String path : paths) {
            mvc.perform(get(path).with(SecurityMockMvcRequestPostProcessors.user("test@aulacita.demo")
                            .roles(role)))
                    .andExpect(status().is(expectedStatus));
        }
    }
}

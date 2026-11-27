package pe.edu.aulacita.appointments;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.test.context.support.WithMockUser;
import org.springframework.test.web.servlet.MockMvc;
import pe.edu.aulacita.config.SecurityConfig;
import pe.edu.aulacita.security.AccountService;
import pe.edu.aulacita.security.DatabaseUserDetailsService;
import pe.edu.aulacita.security.PasswordRecoveryService;

import java.util.List;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doNothing;
import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@WebMvcTest(AppointmentApiController.class)
@Import(SecurityConfig.class)
class AppointmentApiControllerTest {
    @Autowired
    private MockMvc mvc;

    @MockBean
    private AppointmentService appointments;
    @MockBean
    private AccountService accounts;
    @MockBean
    private PasswordRecoveryService passwordRecovery;
    @MockBean
    private DatabaseUserDetailsService userDetailsService;
    @MockBean
    private JdbcTemplate jdbcTemplate;

    @Test
    void rejectsAnonymousApiCalls() throws Exception {
        mvc.perform(get("/api/v1/citas"))
                .andExpect(status().isUnauthorized());
    }

    @Test
    @WithMockUser(roles = "APODERADO")
    void guardianCanListAppointments() throws Exception {
        when(appointments.appointments(anyString(), anyString(), anyInt(), anyInt()))
                .thenReturn(List.of());

        mvc.perform(get("/api/v1/citas"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data").isArray());
    }

    @Test
    @WithMockUser(roles = "APODERADO")
    void guardianCannotCreateScheduleBlocks() throws Exception {
        mvc.perform(post("/api/v1/bloqueos").with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"date\":\"2099-01-10\",\"startTime\":\"10:00\",\"endTime\":\"11:00\",\"reason\":\"Reunión\"}"))
                .andExpect(status().isForbidden());
    }

    @Test
    @WithMockUser(roles = "DOCENTE")
    void confirmWithoutVersionHeaderReturnsBadRequest() throws Exception {
        mvc.perform(post("/api/v1/citas/1/confirmar").with(csrf()))
                .andExpect(status().isBadRequest());
    }

    @Test
    @WithMockUser(roles = "DOCENTE")
    void teacherCanDeleteOwnBlock() throws Exception {
        doNothing().when(appointments).deleteBlock(anyString(), anyString(), anyInt());

        mvc.perform(delete("/api/v1/bloqueos/5").with(csrf()))
                .andExpect(status().isOk());
    }

    @Test
    @WithMockUser(roles = "APODERADO")
    void guardianCannotReachAdminEndpoints() throws Exception {
        mvc.perform(get("/api/v1/admin/estudiantes"))
                .andExpect(status().isForbidden());
    }
}

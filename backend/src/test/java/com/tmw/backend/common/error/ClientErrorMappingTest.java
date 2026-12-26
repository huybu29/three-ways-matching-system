package com.tmw.backend.common.error;

import java.sql.SQLException;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import com.tmw.backend.common.filter.TraceIdFilter;

class ClientErrorMappingTest {

    private MockMvc mockMvc;

    @BeforeEach
    void setUp() {
        this.mockMvc = MockMvcBuilders
                .standaloneSetup(new DummyController())
                .setControllerAdvice(new GlobalExceptionHandler())
                .addFilters(new TraceIdFilter())
                .build();
    }

    @ParameterizedTest
    @CsvSource({
            "uq_invoice_active_natural_key,   DUPLICATE_INVOICE",
            "uq_match_one_active_per_invoice, INVALID_STATE_TRANSITION",
            "uq_purchase_order_number,        DUPLICATE_RESOURCE"
    })
    @DisplayName("Vi phạm UNIQUE (23505) -> 409 với mã lỗi theo ràng buộc, không lộ thông báo của DB")
    void uniqueViolation_mapsTo409(String constraint, String expectedCode) throws Exception {
        mockMvc.perform(get("/test/violation").param("state", "23505").param("constraint", constraint))
                .andExpect(status().isConflict())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.code").value(expectedCode))
                .andExpect(jsonPath("$.trace_id").isNotEmpty())
                .andExpect(content().string(org.hamcrest.Matchers.not(
                        org.hamcrest.Matchers.containsString(constraint))));
    }

    @Test
    @DisplayName("Vi phạm toàn vẹn khác (CHECK) vẫn là 500 để không che lỗi lập trình")
    void otherIntegrityViolation_stays500() throws Exception {
        mockMvc.perform(get("/test/violation").param("state", "23514").param("constraint", "chk_x"))
                .andExpect(status().isInternalServerError());
    }

    @Test
    void missingParameter_mapsTo422() throws Exception {
        mockMvc.perform(get("/test/param"))
                .andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.code").value("VALIDATION_ERROR"))
                .andExpect(jsonPath("$.errors[0].field").value("period"));
    }

    @Test
    void wrongMethod_mapsTo405WithAllowHeader() throws Exception {
        mockMvc.perform(put("/test/param"))
                .andExpect(status().isMethodNotAllowed())
                .andExpect(header().string(HttpHeaders.ALLOW, "GET"))
                .andExpect(jsonPath("$.code").value("METHOD_NOT_ALLOWED"));
    }

    @Test
    void wrongContentType_mapsTo415() throws Exception {
        mockMvc.perform(post("/test/json").contentType(MediaType.TEXT_PLAIN).content("x"))
                .andExpect(status().isUnsupportedMediaType())
                .andExpect(jsonPath("$.code").value("UNSUPPORTED_MEDIA_TYPE"));
    }

    @RestController
    static class DummyController {

        @GetMapping("/test/violation")
        void violation(@RequestParam String state, @RequestParam String constraint) {
            throw new DataIntegrityViolationException(
                    "could not execute statement",
                    new SQLException("violates constraint \"" + constraint + "\"", state)
            );
        }

        @GetMapping("/test/param")
        String param(@RequestParam String period) {
            return period;
        }

        @PostMapping(path = "/test/json", consumes = MediaType.APPLICATION_JSON_VALUE)
        void json(@RequestBody java.util.Map<String, Object> body) {
        }
    }
}

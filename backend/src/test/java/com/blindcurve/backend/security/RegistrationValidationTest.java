package com.blindcurve.backend.security;

import com.blindcurve.backend.common.error.ApiExceptionHandler;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import tools.jackson.databind.json.JsonMapper;
import java.util.Map;

import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.not;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

class RegistrationValidationTest {
    private final AccountService service =
            new AccountService(null, new BCryptPasswordEncoder(4), null, null, null);
    private final org.springframework.test.web.servlet.MockMvc mvc = MockMvcBuilders
            .standaloneSetup(new AccountController(service))
            .setControllerAdvice(new ApiExceptionHandler()).build();

    @Test
    void invalidEmailDisplayNameAndPasswordReturnSafeFieldGuidance() throws Exception {
        reject("disposable-email", "Synthetic", "synthetic-fixture-secret", "Enter a valid email address");
        reject("disposable@example.test", " ", "synthetic-fixture-secret", "Enter a display name");
        reject("disposable@example.test", "Synthetic", "short-123", "Use at least 12 characters");
        reject("disposable@example.test", "Synthetic", "😀".repeat(19), "at most 72 UTF-8 bytes");
    }

    private void reject(String email, String name, String password, String detail) throws Exception {
        var body = JsonMapper.builder().build().writeValueAsString(Map.of(
                "email", email, "displayName", name, "password", password));
        mvc.perform(post("/api/v1/auth/register").contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.detail", containsString(detail)))
                .andExpect(content().string(not(containsString(password))))
                .andExpect(jsonPath("$.trace").doesNotExist());
    }
}

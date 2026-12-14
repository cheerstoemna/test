package com.reverde.auth;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.reverde.auth.token.TokenService;
import com.reverde.auth.user.Role;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;

@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
class AuthServiceTest {

    @Autowired MockMvc mvc;
    @Autowired ObjectMapper json;
    @Autowired TokenService tokens;

    private ResultActions post(String path, String body, String token) throws Exception {
        var request = org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post(path)
                .contentType(MediaType.APPLICATION_JSON).content(body);
        if (token != null) request.header("Authorization", "Bearer " + token);
        return mvc.perform(request);
    }

    private String token(ResultActions result) throws Exception {
        JsonNode body = json.readTree(result.andReturn().getResponse().getContentAsString());
        return body.get("token").asText();
    }

    private String register(String email) throws Exception {
        return token(post("/register", "{\"name\":\"Sami\",\"email\":\"" + email + "\",\"password\":\"long-password-1\"}", null)
                .andExpect(status().isCreated()));
    }

    private String adminToken() throws Exception {
        return token(post("/login", "{\"email\":\"admin@test.tn\",\"password\":\"admin-test-password\"}", null).andExpect(status().isOk()));
    }

    @Test void signUpCreatesAReporterThatCanLogIn() throws Exception {
        String signupToken = register("sami@example.tn");
        assertThat(tokens.read(signupToken)).get().extracting(TokenService.TokenUser::role).isEqualTo(Role.REPORTER);

        post("/login", "{\"email\":\"SAMI@Example.tn\",\"password\":\"long-password-1\"}", null)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.token").isNotEmpty())
                .andExpect(jsonPath("$.user.role").value("REPORTER"))
                .andExpect(jsonPath("$.user.passwordHash").doesNotExist());
        mvc.perform(get("/me").header("Authorization", "Bearer " + signupToken))
                .andExpect(status().isOk()).andExpect(jsonPath("$.email").value("sami@example.tn"));
    }

    @Test void wrongPasswordsUnknownEmailsAndBadTokensAreRefused() throws Exception {
        register("lina@example.tn");
        post("/login", "{\"email\":\"lina@example.tn\",\"password\":\"wrong-password\"}", null)
                .andExpect(status().isUnauthorized()).andExpect(jsonPath("$.detail").value("Wrong email or password"));
        post("/login", "{\"email\":\"nobody@example.tn\",\"password\":\"long-password-1\"}", null)
                .andExpect(status().isUnauthorized()).andExpect(jsonPath("$.detail").value("Wrong email or password"));
        mvc.perform(get("/me")).andExpect(status().isUnauthorized());
        mvc.perform(get("/me").header("Authorization", "Bearer not.a.token")).andExpect(status().isUnauthorized());
        String forged = register("eve@example.tn");
        String[] parts = forged.split("\\.");
        String edited = parts[0] + "." + parts[1].substring(0, parts[1].length() - 2) + "AA." + parts[2];
        assertThat(tokens.read(edited)).isEmpty();
    }

    @Test void signUpValidatesFieldsAndRefusesDuplicateEmails() throws Exception {
        register("dup@example.tn");
        post("/register", "{\"name\":\"Other\",\"email\":\"DUP@example.tn\",\"password\":\"long-password-2\"}", null)
                .andExpect(status().isConflict());
        post("/register", "{\"name\":\"\",\"email\":\"not-an-email\",\"password\":\"short\"}", null)
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errors.name").isNotEmpty())
                .andExpect(jsonPath("$.errors.email").isNotEmpty())
                .andExpect(jsonPath("$.errors.password").isNotEmpty());
        // A sign-up cannot choose its role.
        String token = token(post("/register", "{\"name\":\"Sneaky\",\"email\":\"sneaky@example.tn\",\"password\":\"long-password-3\",\"role\":\"ADMIN\"}", null)
                .andExpect(status().isCreated()));
        assertThat(tokens.read(token)).get().extracting(TokenService.TokenUser::role).isEqualTo(Role.REPORTER);
    }

    @Test void onlyAnAdminCreatesOfficersAndTheLastAdminStays() throws Exception {
        String reporter = register("rep@example.tn");
        String officerBody = "{\"name\":\"Officer Ben\",\"email\":\"ben@reverde.tn\",\"password\":\"officer-pass-1\",\"role\":\"OFFICER\"}";
        post("/users", officerBody, reporter).andExpect(status().isForbidden());
        post("/users", officerBody, null).andExpect(status().isUnauthorized());

        String admin = adminToken();
        post("/users", officerBody, admin).andExpect(status().isCreated()).andExpect(jsonPath("$.role").value("OFFICER"));
        String officer = token(post("/login", "{\"email\":\"ben@reverde.tn\",\"password\":\"officer-pass-1\"}", null));
        assertThat(tokens.read(officer)).get().extracting(TokenService.TokenUser::role).isEqualTo(Role.OFFICER);
        mvc.perform(get("/users").header("Authorization", "Bearer " + officer)).andExpect(status().isForbidden());
        mvc.perform(get("/users").header("Authorization", "Bearer " + admin)).andExpect(status().isOk())
                .andExpect(jsonPath("$[0].role").value("ADMIN"));

        JsonNode me = json.readTree(mvc.perform(get("/me").header("Authorization", "Bearer " + admin)).andReturn().getResponse().getContentAsString());
        mvc.perform(patch("/users/" + me.get("id").asLong() + "/role").header("Authorization", "Bearer " + admin)
                        .contentType(MediaType.APPLICATION_JSON).content("{\"role\":\"REPORTER\"}"))
                .andExpect(status().isConflict());
    }

    @Test void usersCanChangeTheirPassword() throws Exception {
        String token = register("pw@example.tn");
        mvc.perform(put("/me/password").header("Authorization", "Bearer " + token).contentType(MediaType.APPLICATION_JSON)
                .content("{\"currentPassword\":\"wrong\",\"newPassword\":\"new-password-1\"}")).andExpect(status().isBadRequest());
        mvc.perform(put("/me/password").header("Authorization", "Bearer " + token).contentType(MediaType.APPLICATION_JSON)
                .content("{\"currentPassword\":\"long-password-1\",\"newPassword\":\"new-password-1\"}")).andExpect(status().isNoContent());
        post("/login", "{\"email\":\"pw@example.tn\",\"password\":\"new-password-1\"}", null).andExpect(status().isOk());
        post("/login", "{\"email\":\"pw@example.tn\",\"password\":\"long-password-1\"}", null).andExpect(status().isUnauthorized());
    }
}

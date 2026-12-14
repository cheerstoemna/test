package com.reverde.firerisk;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.web.servlet.MockMvc;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@SpringBootTest(properties = {
        "eureka.client.enabled=false",
        "spring.datasource.url=jdbc:h2:mem:fire_risk_test;MODE=PostgreSQL;DB_CLOSE_DELAY=-1",
        "spring.datasource.driver-class-name=org.h2.Driver",
        "spring.datasource.username=sa",
        "spring.datasource.password="
})
@AutoConfigureMockMvc
class FireRiskTests {
    @Autowired MockMvc mockMvc;

    @Test void helloIsUp() throws Exception {
        mockMvc.perform(get("/hello")).andExpect(status().isOk())
            .andExpect(jsonPath("$.status").value("UP"))
            .andExpect(jsonPath("$.service").value("fire-risk-service"))
            .andExpect(jsonPath("$.port").isNumber());
    }

    @Test void documentsTypedResponsesAndGatewayServer() throws Exception {
        mockMvc.perform(get("/v3/api-docs")
                .header("X-Forwarded-Host", "localhost:18080")
                .header("X-Forwarded-Proto", "http")
                .header("X-Forwarded-Prefix", "/fire-risk"))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.paths['/hello'].get.summary").isNotEmpty())
            .andExpect(jsonPath("$.components.schemas.ServiceIdentity.properties.port.type").value("integer"))
            .andExpect(jsonPath("$.servers[0].url").value("http://localhost:18080/fire-risk"));
    }
}

package com.nexus;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.nexus.identity.domain.model.RoleEntity;
import com.nexus.identity.domain.model.UserEntity;
import com.nexus.identity.domain.repository.RoleRepository;
import com.nexus.identity.domain.repository.UserRepository;
import com.nexus.tenant.domain.model.TenantEntity;
import com.nexus.tenant.domain.repository.TenantRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import java.util.Set;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@AutoConfigureMockMvc
@Testcontainers(disabledWithoutDocker = true)
class Phase1TenantIsolationIntegrationTest {

    @Container
    static PostgreSQLContainer<?> postgres = new PostgreSQLContainer<>("postgres:16-alpine");

    @DynamicPropertySource
    static void configureProperties(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", postgres::getJdbcUrl);
        registry.add("spring.datasource.username", postgres::getUsername);
        registry.add("spring.datasource.password", postgres::getPassword);
        registry.add("nexus.outbox.relay.enabled", () -> "false");
    }

    @Autowired private MockMvc mockMvc;
    @Autowired private ObjectMapper objectMapper;
    @Autowired private TenantRepository tenantRepository;
    @Autowired private RoleRepository roleRepository;
    @Autowired private UserRepository userRepository;
    @Autowired private PasswordEncoder passwordEncoder;

    @BeforeEach
    void setup() {
        if (tenantRepository.existsByCodeIgnoreCase("tenant-a")) return;

        TenantEntity tA = new TenantEntity();
        tA.setCode("tenant-a");
        tA.setName("Tenant A");
        tA = tenantRepository.save(tA);

        TenantEntity tB = new TenantEntity();
        tB.setCode("tenant-b");
        tB.setName("Tenant B");
        tB = tenantRepository.save(tB);

        RoleEntity adminRole = roleRepository.findByNameAndTenantIdIsNull("TENANT_ADMIN").orElseThrow();

        UserEntity uA = new UserEntity();
        uA.setTenantId(tA.getId());
        uA.setEmail("admin@tenanta.io");
        uA.setFullName("Admin A");
        uA.setPasswordHash(passwordEncoder.encode("Password123!"));
        uA.setRoles(Set.of(adminRole));
        userRepository.save(uA);

        UserEntity uB = new UserEntity();
        uB.setTenantId(tB.getId());
        uB.setEmail("admin@tenantb.io");
        uB.setFullName("Admin B");
        uB.setPasswordHash(passwordEncoder.encode("Password123!"));
        uB.setRoles(Set.of(adminRole));
        userRepository.save(uB);
    }

    @Test
    void tenantUsersCannotSeeOtherTenantsOrCallPlatformAdminEndpoints() throws Exception {
        MvcResult res = mockMvc.perform(post("/api/v1/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"email\":\"admin@tenantb.io\",\"password\":\"Password123!\"}"))
                .andExpect(status().isOk())
                .andReturn();

        JsonNode json = objectMapper.readTree(res.getResponse().getContentAsString());
        String tokenB = json.get("data").get("accessToken").asText();

        mockMvc.perform(get("/api/v1/users").header("Authorization", "Bearer " + tokenB))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.totalElements").value(1));

        mockMvc.perform(get("/api/v1/platform/tenants").header("Authorization", "Bearer " + tokenB))
                .andExpect(status().isForbidden());
    }
}

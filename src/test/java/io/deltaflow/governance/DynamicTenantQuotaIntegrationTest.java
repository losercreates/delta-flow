package io.deltaflow.governance;

import io.deltaflow.AbstractIntegrationTest;
import io.deltaflow.audit.service.AuditLogStore;
import io.deltaflow.governance.dto.TenantQuotaPolicyDto;
import io.deltaflow.governance.dto.UpdateTenantQuotaRequest;
import io.deltaflow.security.dto.AuthLoginRequest;
import io.deltaflow.security.dto.AuthLoginResponse;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.http.*;
import org.springframework.test.context.TestPropertySource;

import static org.assertj.core.api.Assertions.assertThat;

@DisplayName("Dynamic Multi-Tier Tenant Quotas Integration Test")
@TestPropertySource(properties = {
        "deltaflow.security.enforce-auth=true",
        "deltaflow.security.rate-limit.enabled=true",
        "deltaflow.security.rate-limit.default-rate=3",
        "deltaflow.security.rate-limit.default-burst=3"
})
class DynamicTenantQuotaIntegrationTest extends AbstractIntegrationTest {

    @Autowired
    private TestRestTemplate restTemplate;

    @Autowired
    private AuditLogStore auditLogStore;

    private String loginAs(String username, String tenantId) {
        AuthLoginRequest req = new AuthLoginRequest(username, "password123", tenantId);
        ResponseEntity<AuthLoginResponse> res = restTemplate.postForEntity("/api/v1/auth/login", req, AuthLoginResponse.class);
        assertThat(res.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(res.getBody()).isNotNull();
        return res.getBody().token();
    }

    @Test
    @DisplayName("Should enforce distinct STANDARD vs ENTERPRISE tiers and apply live quota upgrades immediately without restart")
    void shouldEnforceAndDynamicallyUpgradeTenantQuotasLive() {
        String adminToken = loginAs("admin", "default");
        String vipTenant = "tenant-enterprise-vip";
        String basicTenant = "tenant-standard-basic";

        // 1. Assign ENTERPRISE tier (5000 rate, 10000 burst) to vipTenant via admin endpoint
        HttpHeaders adminHeaders = new HttpHeaders();
        adminHeaders.setBearerAuth(adminToken);
        adminHeaders.setContentType(MediaType.APPLICATION_JSON);

        UpdateTenantQuotaRequest enterpriseReq = new UpdateTenantQuotaRequest(
                "ENTERPRISE", null, null, true, "Institutional high-volume client"
        );
        ResponseEntity<TenantQuotaPolicyDto> vipPolicyRes = restTemplate.exchange(
                "/api/v1/governance/quotas/" + vipTenant,
                HttpMethod.PUT,
                new HttpEntity<>(enterpriseReq, adminHeaders),
                TenantQuotaPolicyDto.class
        );
        assertThat(vipPolicyRes.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(vipPolicyRes.getBody()).isNotNull();
        assertThat(vipPolicyRes.getBody().tier()).isEqualTo("ENTERPRISE");
        assertThat(vipPolicyRes.getBody().burstCapacity()).isEqualTo(10000L);

        // 2. Authenticate traffic tokens for both tenants
        String vipToken = loginAs("admin", vipTenant);
        String basicToken = loginAs("admin", basicTenant);

        HttpHeaders vipCallHeaders = new HttpHeaders();
        vipCallHeaders.setBearerAuth(vipToken);

        HttpHeaders basicCallHeaders = new HttpHeaders();
        basicCallHeaders.setBearerAuth(basicToken);

        // 3. Verify basicTenant throttles cleanly at default burst (3) while vipTenant sails through
        int basicRateLimited = 0;
        for (int i = 0; i < 8; i++) {
            ResponseEntity<String> r = restTemplate.exchange("/api/v1/auth/me", HttpMethod.GET, new HttpEntity<>(basicCallHeaders), String.class);
            if (r.getStatusCode() == HttpStatus.TOO_MANY_REQUESTS) {
                basicRateLimited++;
            } else {
                assertThat(r.getHeaders().getFirst("X-RateLimit-Limit")).isEqualTo("3");
            }
        }
        assertThat(basicRateLimited).isGreaterThan(0);

        for (int i = 0; i < 15; i++) {
            ResponseEntity<String> r = restTemplate.exchange("/api/v1/auth/me", HttpMethod.GET, new HttpEntity<>(vipCallHeaders), String.class);
            assertThat(r.getStatusCode()).isEqualTo(HttpStatus.OK);
            assertThat(r.getHeaders().getFirst("X-RateLimit-Limit")).isEqualTo("10000");
        }

        // 4. Dynamically upgrade basicTenant to CUSTOM (rate=50, burst=50) WITHOUT restarting application
        UpdateTenantQuotaRequest upgradeReq = new UpdateTenantQuotaRequest(
                "CUSTOM", 50L, 50L, true, "Live peak traffic upgrade"
        );
        ResponseEntity<TenantQuotaPolicyDto> upgradedRes = restTemplate.exchange(
                "/api/v1/governance/quotas/" + basicTenant,
                HttpMethod.PUT,
                new HttpEntity<>(upgradeReq, adminHeaders),
                TenantQuotaPolicyDto.class
        );
        assertThat(upgradedRes.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(upgradedRes.getBody()).isNotNull();
        assertThat(upgradedRes.getBody().burstCapacity()).isEqualTo(50L);

        // 5. Verify basicTenant immediately accepts traffic under the newly raised ceiling
        for (int i = 0; i < 10; i++) {
            ResponseEntity<String> r = restTemplate.exchange("/api/v1/auth/me", HttpMethod.GET, new HttpEntity<>(basicCallHeaders), String.class);
            assertThat(r.getStatusCode()).isEqualTo(HttpStatus.OK);
            assertThat(r.getHeaders().getFirst("X-RateLimit-Limit")).isEqualTo("50");
        }

        // 6. Verify list & lookup endpoints and audit trail emission
        ResponseEntity<TenantQuotaPolicyDto[]> listRes = restTemplate.exchange(
                "/api/v1/governance/quotas",
                HttpMethod.GET,
                new HttpEntity<>(adminHeaders),
                TenantQuotaPolicyDto[].class
        );
        assertThat(listRes.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(listRes.getBody()).isNotEmpty();
        assertThat(auditLogStore.getAll().stream()
                .anyMatch(e -> "TENANT_QUOTA_UPDATED".equals(e.eventType()) && basicTenant.equals(e.tenantId())))
                .isTrue();
    }

    @Test
    @DisplayName("Should allow VIEWER reads on quota policies while blocking non-ADMIN quota mutations with HTTP 403")
    void shouldEnforceRbacOnQuotaEndpoints() {
        String viewerToken = loginAs("viewer", "default");
        HttpHeaders viewerHeaders = new HttpHeaders();
        viewerHeaders.setBearerAuth(viewerToken);
        viewerHeaders.setContentType(MediaType.APPLICATION_JSON);

        ResponseEntity<TenantQuotaPolicyDto> readRes = restTemplate.exchange(
                "/api/v1/governance/quotas/tenant-viewer-check",
                HttpMethod.GET,
                new HttpEntity<>(viewerHeaders),
                TenantQuotaPolicyDto.class
        );
        assertThat(readRes.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(readRes.getBody()).isNotNull();
        assertThat(readRes.getBody().tier()).isEqualTo("STANDARD");

        UpdateTenantQuotaRequest req = new UpdateTenantQuotaRequest("ENTERPRISE", null, null, true, "Unauthorized attempt");
        ResponseEntity<String> forbiddenRes = restTemplate.exchange(
                "/api/v1/governance/quotas/tenant-viewer-check",
                HttpMethod.PUT,
                new HttpEntity<>(req, viewerHeaders),
                String.class
        );
        assertThat(forbiddenRes.getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN);
    }
}

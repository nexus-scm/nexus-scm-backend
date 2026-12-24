package com.nexus.scm;

import com.nexus.scm.core.ApiException;
import com.nexus.scm.core.ApiResponse;
import com.nexus.scm.core.PageResponse;
import com.nexus.scm.core.SecurityConstants;
import com.nexus.scm.events.EventBusService;
import com.nexus.scm.modules.AutomationController;
import com.nexus.scm.security.JwtService;
import io.jsonwebtoken.Claims;
import org.junit.jupiter.api.Test;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

class NexusScmUnitTest {

    @Test
    void csvCellNeutralizesFormulaInjection() {
        assertEquals("\"'=SUM(A1:A2)\"", SecurityConstants.csvCell("=SUM(A1:A2)"));
        assertEquals("\"'+cmd|'/C calc'!A0\"", SecurityConstants.csvCell("+cmd|'/C calc'!A0"));
        assertEquals("\"'-1+1\"", SecurityConstants.csvCell("-1+1"));
        assertEquals("\"'@IMPORTXML\"", SecurityConstants.csvCell("@IMPORTXML"));
        assertEquals("\"normal \"\"quoted\"\"\"", SecurityConstants.csvCell("normal \"quoted\""));
    }

    @Test
    void apiResponseAndPageEnvelopeMatchContract() {
        ApiResponse<String> ok = ApiResponse.ok("payload", "done");
        assertTrue(ok.success());
        assertEquals("payload", ok.data());
        assertNull(ok.error());
        assertNotNull(ok.timestamp());

        PageResponse<String> page = PageResponse.of(List.of("a", "b"), 0, 2, 5);
        assertEquals(3, page.totalPages());
        assertFalse(page.last());
    }

    @Test
    void jwtSignVerifyAndTamperRejection() {
        JwtService jwt = new JwtService("test-secret-key-must-be-at-least-32-bytes-long!", 900, 604800);
        String token = jwt.signAccessToken("usr-1", "ten-acme", "admin@acme.io", SecurityConstants.ROLE_TENANT_ADMIN, 1, null);
        Claims claims = jwt.verify(token);
        assertEquals("usr-1", claims.getSubject());
        assertEquals("ten-acme", claims.get("tenantId"));
        assertThrows(Exception.class, () -> jwt.verify(token + "tampered"));
    }

    @Test
    void kahnDagValidationAcceptsAcyclicAndRejectsCycles() {
        List<Map<String, Object>> nodes = List.of(
                Map.of("id", "n1"), Map.of("id", "n2"), Map.of("id", "n3")
        );
        List<Map<String, Object>> acyclicEdges = List.of(
                Map.of("source", "n1", "target", "n2"),
                Map.of("source", "n2", "target", "n3")
        );
        assertDoesNotThrow(() -> AutomationController.validateDag(nodes, acyclicEdges));

        List<Map<String, Object>> cyclicEdges = List.of(
                Map.of("source", "n1", "target", "n2"),
                Map.of("source", "n2", "target", "n3"),
                Map.of("source", "n3", "target", "n1")
        );
        ApiException ex = assertThrows(ApiException.class, () -> AutomationController.validateDag(nodes, cyclicEdges));
        assertEquals("WORKFLOW_CYCLE_DETECTED", ex.getCode());
    }

    @Test
    void webhookSsrfBlocklistBlocksPrivateAndLoopbackUrls() {
        assertFalse(EventBusService.isSafeWebhookUrl("http://localhost:8080/hook"));
        assertFalse(EventBusService.isSafeWebhookUrl("http://127.0.0.1/hook"));
        assertFalse(EventBusService.isSafeWebhookUrl("http://169.254.169.254/latest/meta-data/"));
        assertFalse(EventBusService.isSafeWebhookUrl("http://10.0.0.5/internal"));
        assertFalse(EventBusService.isSafeWebhookUrl("ftp://example.com/hook"));
    }

    @Test
    void defaultRbacMatrixAndBcryptCheck() {
        assertEquals(6, SecurityConstants.ALL_ROLES.size());
        assertEquals(11, SecurityConstants.ALL_PERMISSIONS.size());
        assertEquals(11, SecurityConstants.ALL_MODULES.size());
        assertTrue(SecurityConstants.DEFAULT_RBAC_MATRIX.get(SecurityConstants.ROLE_WAREHOUSE_MANAGER)
                .contains(SecurityConstants.PERM_WMS_RF));

        BCryptPasswordEncoder encoder = new BCryptPasswordEncoder(10);
        String hash = encoder.encode("password123");
        assertTrue(encoder.matches("password123", hash));
        assertFalse(encoder.matches("wrong", hash));
    }
}

package com.nexus.scm.security;

import java.util.List;

public record AuthContext(
        String userId,
        String tenantId,
        String email,
        String fullName,
        String role,
        String warehouseScope,
        String tenantStatus,
        String impersonatedBy,
        List<String> permissions,
        List<String> enabledModules,
        boolean apiKeyAuth
) {}

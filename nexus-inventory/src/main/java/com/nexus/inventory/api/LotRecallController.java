package com.nexus.inventory.api;

import com.nexus.inventory.domain.model.LotQuarantineEntity;
import com.nexus.inventory.domain.repository.LotQuarantineRepository;
import com.nexus.shared.api.ApiResponse;
import com.nexus.shared.exception.ConflictException;
import com.nexus.shared.security.Permissions;
import com.nexus.shared.tenant.TenantContext;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.UUID;

@RestController
@RequestMapping("/api/v1/inventory/lots")
public class LotRecallController {

    private final LotQuarantineRepository repository;

    public LotRecallController(LotQuarantineRepository repository) {
        this.repository = repository;
    }

    @GetMapping("/{lotNumber}/quarantines")
    @PreAuthorize("hasAuthority('" + Permissions.INVENTORY_STOCK_VIEW + "')")
    @Transactional(readOnly = true)
    public ApiResponse<List<LotQuarantineEntity>> trace(@PathVariable String lotNumber) {
        if (lotNumber == null || lotNumber.isBlank()) {
            throw new IllegalArgumentException("Lot number must not be blank");
        }
        return ApiResponse.ok(repository.findByTenantIdAndLotNumberIgnoreCase(TenantContext.requireTenantId(), lotNumber.trim()));
    }

    @PostMapping("/{lotNumber}/quarantine")
    @PreAuthorize("hasAuthority('" + Permissions.INVENTORY_STOCK_ADJUST + "')")
    @Transactional
    public ApiResponse<LotQuarantineEntity> quarantine(@PathVariable String lotNumber, @Valid @RequestBody QuarantineRequest req) {
        UUID tenantId = TenantContext.requireTenantId();
        String normalizedLot = lotNumber.trim().toUpperCase();
        String normalizedSku = req.sku().trim().toUpperCase();

        boolean alreadyQuarantined = repository.findByTenantIdAndLotNumberIgnoreCase(tenantId, normalizedLot).stream()
                .anyMatch(existing -> existing.isQuarantined() && existing.getSku().equalsIgnoreCase(normalizedSku));
        if (alreadyQuarantined) {
            throw new ConflictException("LOT_ALREADY_QUARANTINED", "Lot " + normalizedLot + " for SKU " + normalizedSku + " is already quarantined");
        }

        LotQuarantineEntity q = new LotQuarantineEntity();
        q.setTenantId(tenantId);
        q.setLotNumber(normalizedLot);
        q.setSku(normalizedSku);
        q.setReason(req.reason() != null ? req.reason().trim() : "QA Recall Hold");
        q.setQuarantined(true);
        return ApiResponse.ok(repository.save(q));
    }

    public record QuarantineRequest(@NotBlank String sku, String reason) {}
}

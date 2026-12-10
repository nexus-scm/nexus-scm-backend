package com.nexus;

import com.nexus.audit.application.AuditService;
import com.nexus.inventory.application.InventoryService;
import com.nexus.inventory.application.ReservationService;
import com.nexus.inventory.domain.model.StockBalanceEntity;
import com.nexus.inventory.domain.repository.InventoryLedgerRepository;
import com.nexus.inventory.domain.repository.InventoryReservationRepository;
import com.nexus.inventory.domain.repository.InventoryTransferRepository;
import com.nexus.inventory.domain.repository.StockBalanceRepository;
import com.nexus.shared.exception.ConflictException;
import com.nexus.shared.outbox.OutboxService;
import com.nexus.shared.tenant.TenantContext;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;

import java.math.BigDecimal;
import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.when;

class Phase3InventoryUnitTest {

    @AfterEach
    void cleanup() {
        TenantContext.clear();
    }

    @Test
    void stockBalanceCalculatesAvailableToPromiseCorrectly() {
        StockBalanceEntity balance = new StockBalanceEntity();
        balance.setOnHandQuantity(new BigDecimal("100"));
        balance.setReservedQuantity(new BigDecimal("35"));
        assertEquals(new BigDecimal("65"), balance.getAvailableQuantity());
    }

    @Test
    void reservationPreventsOversellingWhenAtpInsufficient() {
        UUID tenantId = UUID.randomUUID();
        UUID skuId = UUID.randomUUID();
        UUID locationId = UUID.randomUUID();
        TenantContext.set(tenantId, UUID.randomUUID(), "inv@nexus.io", false, null);

        StockBalanceRepository balRepo = Mockito.mock(StockBalanceRepository.class);
        InventoryLedgerRepository ledgerRepo = Mockito.mock(InventoryLedgerRepository.class);
        InventoryReservationRepository resRepo = Mockito.mock(InventoryReservationRepository.class);
        InventoryTransferRepository trfRepo = Mockito.mock(InventoryTransferRepository.class);
        OutboxService outbox = Mockito.mock(OutboxService.class);
        AuditService audit = Mockito.mock(AuditService.class);

        InventoryService invService = new InventoryService(balRepo, ledgerRepo, trfRepo, outbox, audit);
        ReservationService resService = new ReservationService(balRepo, resRepo, invService, outbox);

        StockBalanceEntity existing = new StockBalanceEntity();
        existing.setId(UUID.randomUUID());
        existing.setTenantId(tenantId);
        existing.setSkuId(skuId);
        existing.setSku("NX-PRO-400");
        existing.setLocationId(locationId);
        existing.setOnHandQuantity(new BigDecimal("10"));
        existing.setReservedQuantity(new BigDecimal("4"));

        when(balRepo.findForUpdate(tenantId, skuId, locationId)).thenReturn(Optional.of(existing));

        assertThrows(ConflictException.class, () ->
                resService.reserveStock(UUID.randomUUID(), skuId, "NX-PRO-400", locationId, new BigDecimal("7")));

        when(balRepo.save(any())).thenAnswer(inv -> inv.getArgument(0));
        when(resRepo.save(any())).thenAnswer(inv -> inv.getArgument(0));

        var reserved = resService.reserveStock(UUID.randomUUID(), skuId, "NX-PRO-400", locationId, new BigDecimal("6"));
        assertEquals(new BigDecimal("6"), reserved.quantity());
        assertEquals(new BigDecimal("0"), existing.getAvailableQuantity());
    }
}

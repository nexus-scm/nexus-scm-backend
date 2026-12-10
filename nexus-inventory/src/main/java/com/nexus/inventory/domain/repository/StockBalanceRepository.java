package com.nexus.inventory.domain.repository;

import com.nexus.inventory.domain.model.StockBalanceEntity;
import jakarta.persistence.LockModeType;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface StockBalanceRepository extends JpaRepository<StockBalanceEntity, UUID> {

    Page<StockBalanceEntity> findByTenantIdOrderBySkuAsc(UUID tenantId, Pageable pageable);

    Page<StockBalanceEntity> findByTenantIdAndSkuContainingIgnoreCaseOrderBySkuAsc(UUID tenantId, String sku, Pageable pageable);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select s from StockBalanceEntity s where s.tenantId = :tenantId and s.skuId = :skuId and s.locationId = :locationId")
    Optional<StockBalanceEntity> findForUpdate(UUID tenantId, UUID skuId, UUID locationId);

    @Query("select s from StockBalanceEntity s where s.tenantId = :tenantId and (s.onHandQuantity - s.reservedQuantity) <= s.reorderPoint")
    List<StockBalanceEntity> findLowStock(UUID tenantId);
}

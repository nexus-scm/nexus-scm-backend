package com.nexus.product.application;

import com.nexus.product.domain.model.ProductEntity;
import com.nexus.product.domain.repository.ProductRepository;
import com.nexus.shared.api.PageResponse;
import com.nexus.shared.events.KafkaTopics;
import com.nexus.shared.exception.ConflictException;
import com.nexus.shared.outbox.OutboxService;
import com.nexus.shared.tenant.TenantContext;
import org.springframework.data.domain.Pageable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.util.Map;
import java.util.UUID;

@Service
public class ProductService {

    private final ProductRepository productRepository;
    private final OutboxService outboxService;

    public ProductService(ProductRepository productRepository, OutboxService outboxService) {
        this.productRepository = productRepository;
        this.outboxService = outboxService;
    }

    @Transactional(readOnly = true)
    public PageResponse<ProductDto> list(Pageable pageable) {
        UUID tenantId = TenantContext.requireTenantId();
        return PageResponse.from(productRepository.findByTenantIdOrderByNameAsc(tenantId, pageable).map(ProductDto::from));
    }

    @Transactional
    public ProductDto create(String sku, String name, String category, String uom, String barcode,
                             BigDecimal unitPrice, BigDecimal costPrice) {
        UUID tenantId = TenantContext.requireTenantId();
        if (productRepository.existsByTenantIdAndSkuIgnoreCase(tenantId, sku)) {
            throw new ConflictException("SKU_EXISTS", "Product SKU already exists: " + sku);
        }
        ProductEntity p = new ProductEntity();
        p.setTenantId(tenantId);
        p.setSku(sku.trim().toUpperCase());
        p.setName(name.trim());
        p.setCategory(category);
        p.setUom(uom != null && !uom.isBlank() ? uom : "EA");
        p.setBarcode(barcode);
        p.setUnitPrice(unitPrice != null ? unitPrice : BigDecimal.ZERO);
        p.setCostPrice(costPrice != null ? costPrice : BigDecimal.ZERO);
        ProductEntity saved = productRepository.save(p);

        outboxService.enqueue(KafkaTopics.PRODUCT_EVENTS_V1, "ProductCreated", saved.getId(),
                Map.of("sku", saved.getSku(), "name", saved.getName()));
        return ProductDto.from(saved);
    }

    public record ProductDto(UUID id, String sku, String name, String category, String uom, String barcode,
                             BigDecimal unitPrice, BigDecimal costPrice, String status) {
        public static ProductDto from(ProductEntity p) {
            return new ProductDto(p.getId(), p.getSku(), p.getName(), p.getCategory(), p.getUom(),
                    p.getBarcode(), p.getUnitPrice(), p.getCostPrice(), p.getStatus().name());
        }
    }
}

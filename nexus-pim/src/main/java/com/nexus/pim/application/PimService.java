package com.nexus.pim.application;

import com.nexus.pim.domain.model.CatalogListingEntity;
import com.nexus.pim.domain.repository.CatalogListingRepository;
import com.nexus.shared.events.KafkaTopics;
import com.nexus.shared.outbox.OutboxService;
import com.nexus.shared.tenant.TenantContext;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.Map;
import java.util.UUID;

@Service
public class PimService {

    private final CatalogListingRepository repository;
    private final OutboxService outboxService;

    public PimService(CatalogListingRepository repository, OutboxService outboxService) {
        this.repository = repository;
        this.outboxService = outboxService;
    }

    @Transactional(readOnly = true)
    public List<CatalogListingEntity> listForProduct(UUID productId) {
        return repository.findByTenantIdAndProductId(TenantContext.requireTenantId(), productId);
    }

    @Transactional
    public CatalogListingEntity publishToChannel(UUID productId, String channel, int completenessPct) {
        UUID tenantId = TenantContext.requireTenantId();
        CatalogListingEntity listing = new CatalogListingEntity();
        listing.setTenantId(tenantId);
        listing.setProductId(productId);
        listing.setChannel(channel.trim().toUpperCase());
        listing.setCompletenessPct(completenessPct);
        listing.setPublished(true);
        CatalogListingEntity saved = repository.save(listing);

        outboxService.enqueue(KafkaTopics.PRODUCT_EVENTS_V1, "ProductPublished", productId,
                Map.of("productId", productId.toString(), "channel", saved.getChannel()));
        return saved;
    }
}

package com.nexus.organization.application;

import com.nexus.organization.domain.model.FacilityEntity;
import com.nexus.organization.domain.model.LocationEntity;
import com.nexus.organization.domain.repository.FacilityRepository;
import com.nexus.organization.domain.repository.LocationRepository;
import com.nexus.shared.api.PageResponse;
import com.nexus.shared.exception.ConflictException;
import com.nexus.shared.exception.ResourceNotFoundException;
import com.nexus.shared.tenant.TenantContext;
import org.springframework.data.domain.Pageable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.UUID;

@Service
public class OrganizationService {

    private final FacilityRepository facilityRepository;
    private final LocationRepository locationRepository;

    public OrganizationService(FacilityRepository facilityRepository, LocationRepository locationRepository) {
        this.facilityRepository = facilityRepository;
        this.locationRepository = locationRepository;
    }

    @Transactional(readOnly = true)
    public PageResponse<FacilityDto> listFacilities(Pageable pageable) {
        UUID tenantId = TenantContext.requireTenantId();
        return PageResponse.from(facilityRepository.findByTenantIdOrderByNameAsc(tenantId, pageable).map(FacilityDto::from));
    }

    @Transactional
    public FacilityDto createFacility(String code, String name, FacilityEntity.FacilityType type, String region, String timezone) {
        UUID tenantId = TenantContext.requireTenantId();
        if (facilityRepository.existsByTenantIdAndCodeIgnoreCase(tenantId, code)) {
            throw new ConflictException("FACILITY_EXISTS", "Facility code already exists: " + code);
        }
        FacilityEntity f = new FacilityEntity();
        f.setTenantId(tenantId);
        f.setCode(code.trim().toUpperCase());
        f.setName(name.trim());
        f.setFacilityType(type != null ? type : FacilityEntity.FacilityType.WAREHOUSE);
        f.setRegion(region);
        f.setTimezone(timezone != null && !timezone.isBlank() ? timezone : "UTC");
        return FacilityDto.from(facilityRepository.save(f));
    }

    @Transactional(readOnly = true)
    public PageResponse<LocationDto> listLocations(UUID facilityId, Pageable pageable) {
        UUID tenantId = TenantContext.requireTenantId();
        facilityRepository.findByIdAndTenantId(facilityId, tenantId)
                .orElseThrow(() -> new ResourceNotFoundException("Facility", facilityId));
        return PageResponse.from(locationRepository.findByTenantIdAndFacilityIdOrderByBinCodeAsc(tenantId, facilityId, pageable).map(LocationDto::from));
    }

    @Transactional
    public LocationDto createLocation(UUID facilityId, String zone, String aisle, String binCode, String storageType) {
        UUID tenantId = TenantContext.requireTenantId();
        facilityRepository.findByIdAndTenantId(facilityId, tenantId)
                .orElseThrow(() -> new ResourceNotFoundException("Facility", facilityId));
        if (locationRepository.existsByTenantIdAndFacilityIdAndBinCodeIgnoreCase(tenantId, facilityId, binCode)) {
            throw new ConflictException("BIN_EXISTS", "Bin code already exists in facility: " + binCode);
        }
        LocationEntity loc = new LocationEntity();
        loc.setTenantId(tenantId);
        loc.setFacilityId(facilityId);
        loc.setZone(zone.trim());
        loc.setAisle(aisle);
        loc.setBinCode(binCode.trim().toUpperCase());
        loc.setStorageType(storageType != null && !storageType.isBlank() ? storageType : "PICKABLE");
        return LocationDto.from(locationRepository.save(loc));
    }

    public record FacilityDto(UUID id, String code, String name, String facilityType, String region, String timezone, boolean active) {
        public static FacilityDto from(FacilityEntity f) {
            return new FacilityDto(f.getId(), f.getCode(), f.getName(), f.getFacilityType().name(), f.getRegion(), f.getTimezone(), f.isActive());
        }
    }

    public record LocationDto(UUID id, UUID facilityId, String zone, String aisle, String binCode, String storageType, boolean active) {
        public static LocationDto from(LocationEntity l) {
            return new LocationDto(l.getId(), l.getFacilityId(), l.getZone(), l.getAisle(), l.getBinCode(), l.getStorageType(), l.isActive());
        }
    }
}

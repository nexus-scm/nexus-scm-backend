package com.nexus.organization.api;

import com.nexus.organization.application.OrganizationService;
import com.nexus.organization.domain.model.FacilityEntity;
import com.nexus.shared.api.ApiResponse;
import com.nexus.shared.api.PageResponse;
import com.nexus.shared.security.Permissions;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import org.springframework.data.domain.PageRequest;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.UUID;

@RestController
@RequestMapping("/api/v1/organizations")
public class OrganizationController {

    private final OrganizationService orgService;

    public OrganizationController(OrganizationService orgService) {
        this.orgService = orgService;
    }

    @GetMapping("/facilities")
    @PreAuthorize("hasAuthority('" + Permissions.ORG_FACILITY_VIEW + "')")
    public ApiResponse<PageResponse<OrganizationService.FacilityDto>> listFacilities(
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "25") int size
    ) {
        return ApiResponse.ok(orgService.listFacilities(PageRequest.of(page, Math.min(size, 100))));
    }

    @PostMapping("/facilities")
    @PreAuthorize("hasAuthority('" + Permissions.ORG_FACILITY_MANAGE + "')")
    public ApiResponse<OrganizationService.FacilityDto> createFacility(@Valid @RequestBody CreateFacilityRequest request) {
        return ApiResponse.ok(orgService.createFacility(request.code(), request.name(), request.facilityType(), request.region(), request.timezone()));
    }

    @GetMapping("/facilities/{facilityId}/locations")
    @PreAuthorize("hasAuthority('" + Permissions.ORG_FACILITY_VIEW + "')")
    public ApiResponse<PageResponse<OrganizationService.LocationDto>> listLocations(
            @PathVariable UUID facilityId,
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "25") int size
    ) {
        return ApiResponse.ok(orgService.listLocations(facilityId, PageRequest.of(page, Math.min(size, 100))));
    }

    @PostMapping("/facilities/{facilityId}/locations")
    @PreAuthorize("hasAuthority('" + Permissions.ORG_FACILITY_MANAGE + "')")
    public ApiResponse<OrganizationService.LocationDto> createLocation(
            @PathVariable UUID facilityId,
            @Valid @RequestBody CreateLocationRequest request
    ) {
        return ApiResponse.ok(orgService.createLocation(facilityId, request.zone(), request.aisle(), request.binCode(), request.storageType()));
    }

    public record CreateFacilityRequest(@NotBlank String code, @NotBlank String name, FacilityEntity.FacilityType facilityType, String region, String timezone) {}
    public record CreateLocationRequest(@NotBlank String zone, String aisle, @NotBlank String binCode, String storageType) {}
}

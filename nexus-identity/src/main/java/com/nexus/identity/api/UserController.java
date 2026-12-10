package com.nexus.identity.api;

import com.nexus.identity.application.AuthService;
import com.nexus.identity.application.UserManagementService;
import com.nexus.shared.api.ApiResponse;
import com.nexus.shared.api.PageResponse;
import com.nexus.shared.security.Permissions;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.Size;
import org.springframework.data.domain.PageRequest;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.Set;
import java.util.UUID;

@RestController
@RequestMapping("/api/v1/users")
public class UserController {

    private final UserManagementService userService;

    public UserController(UserManagementService userService) {
        this.userService = userService;
    }

    @GetMapping
    @PreAuthorize("hasAuthority('" + Permissions.TENANT_USERS_MANAGE + "')")
    public ApiResponse<PageResponse<AuthService.UserProfile>> list(
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "25") int size
    ) {
        return ApiResponse.ok(userService.listUsers(PageRequest.of(page, Math.min(size, 100))));
    }

    @PostMapping
    @PreAuthorize("hasAuthority('" + Permissions.TENANT_USERS_MANAGE + "')")
    public ApiResponse<AuthService.UserProfile> create(@Valid @RequestBody CreateUserRequest request) {
        return ApiResponse.ok(userService.createUser(request.email(), request.fullName(), request.password(), request.roles()));
    }

    @PatchMapping("/{id}/roles")
    @PreAuthorize("hasAuthority('" + Permissions.TENANT_USERS_MANAGE + "')")
    public ApiResponse<AuthService.UserProfile> updateRoles(@PathVariable UUID id, @Valid @RequestBody UpdateRolesRequest request) {
        return ApiResponse.ok(userService.updateRoles(id, request.roles()));
    }

    @GetMapping("/roles")
    @PreAuthorize("hasAuthority('" + Permissions.TENANT_USERS_MANAGE + "')")
    public ApiResponse<List<UserManagementService.RoleDto>> listRoles() {
        return ApiResponse.ok(userService.listRoles());
    }

    public record CreateUserRequest(
            @NotBlank @Email String email,
            @NotBlank @Size(min = 2, max = 120) String fullName,
            @NotBlank @Size(min = 8, max = 100) String password,
            @NotEmpty Set<String> roles
    ) {}

    public record UpdateRolesRequest(@NotEmpty Set<String> roles) {}
}

package com.nexus.ai.api;

import com.nexus.ai.application.AiCopilotToolService;
import com.nexus.shared.api.ApiResponse;
import com.nexus.shared.security.Permissions;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/ai")
public class AiCopilotController {

    private final AiCopilotToolService copilotService;

    public AiCopilotController(AiCopilotToolService copilotService) {
        this.copilotService = copilotService;
    }

    @PostMapping("/query")
    @PreAuthorize("hasAuthority('" + Permissions.ANALYTICS_REPORT_VIEW + "')")
    public ApiResponse<AiCopilotToolService.CopilotResponse> query(@Valid @RequestBody QueryRequest request) {
        return ApiResponse.ok(copilotService.answerOperationalQuery(request.question()));
    }

    public record QueryRequest(@NotBlank String question) {}
}

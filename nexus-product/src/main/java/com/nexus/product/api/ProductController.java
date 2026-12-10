package com.nexus.product.api;

import com.nexus.product.application.ProductService;
import com.nexus.shared.api.ApiResponse;
import com.nexus.shared.api.PageResponse;
import com.nexus.shared.security.Permissions;
import jakarta.validation.Valid;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.NotBlank;
import org.springframework.data.domain.PageRequest;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.math.BigDecimal;

@RestController
@RequestMapping("/api/v1/products")
public class ProductController {

    private final ProductService productService;

    public ProductController(ProductService productService) {
        this.productService = productService;
    }

    @GetMapping
    @PreAuthorize("hasAuthority('" + Permissions.OMS_ORDER_VIEW + "') or hasAuthority('" + Permissions.INVENTORY_STOCK_VIEW + "')")
    public ApiResponse<PageResponse<ProductService.ProductDto>> list(
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "25") int size
    ) {
        return ApiResponse.ok(productService.list(PageRequest.of(page, Math.min(size, 100))));
    }

    @PostMapping
    @PreAuthorize("hasAuthority('" + Permissions.ORG_FACILITY_MANAGE + "')")
    public ApiResponse<ProductService.ProductDto> create(@Valid @RequestBody CreateProductRequest request) {
        return ApiResponse.ok(productService.create(
                request.sku(), request.name(), request.category(), request.uom(),
                request.barcode(), request.unitPrice(), request.costPrice()
        ));
    }

    public record CreateProductRequest(
            @NotBlank String sku, @NotBlank String name, String category, String uom,
            String barcode, @DecimalMin("0.00") BigDecimal unitPrice, @DecimalMin("0.00") BigDecimal costPrice
    ) {}
}

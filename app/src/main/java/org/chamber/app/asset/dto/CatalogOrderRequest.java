package org.chamber.app.asset.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import java.util.List;

/** PUT /catalog/order：覆盖保存用户目录顺序。 */
public record CatalogOrderRequest(List<Member> items) {
    public record Member(
            @NotBlank @Size(max = 16) String marketCode,
            @NotBlank @Size(max = 32) String symbol) {}
}
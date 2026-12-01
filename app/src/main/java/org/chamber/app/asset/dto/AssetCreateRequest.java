package org.chamber.app.asset.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

/** 023 新增资产请求；不收数量/均价，新建为零持仓资产。 */
public record AssetCreateRequest(
        String marketCode,
        @NotBlank @Size(max = 32) String symbol,
        @NotBlank @Size(max = 128) String name,
        @NotBlank @Size(max = 16) String currency) {
}

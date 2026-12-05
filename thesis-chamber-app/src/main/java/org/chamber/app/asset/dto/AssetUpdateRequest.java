package org.chamber.app.asset.dto;

import jakarta.validation.constraints.Size;

/** 024 只允许编辑名称/计价币种/采集状态；标的身份不可变。 */
public record AssetUpdateRequest(
        String marketCode,
        String symbol,
        @Size(max = 128) String name,
        @Size(max = 16) String currency,
        String feedStatus,
        String status) {
}

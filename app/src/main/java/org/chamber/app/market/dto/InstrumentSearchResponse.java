package org.chamber.app.market.dto;

import java.util.List;

/** 027 候选身份响应；assetId 非空表示该标的已由当前用户录入。 */
public record InstrumentSearchResponse(List<Candidate> candidates, boolean degraded) {
    public record Candidate(String marketCode, String symbol, String name, String assetType,
                            String currency, String unit, String provider, Long assetId) {}
}

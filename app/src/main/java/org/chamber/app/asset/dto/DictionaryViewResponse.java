package org.chamber.app.asset.dto;

import java.util.List;

/** GET /catalog?view=DICTIONARY：只读全局配置，不含用户资产与计数。 */
public record DictionaryViewResponse(List<CatalogResponse.CatalogType> types) {
}

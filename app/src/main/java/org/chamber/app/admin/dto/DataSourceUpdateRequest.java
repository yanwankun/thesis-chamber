package org.chamber.app.admin.dto;

import java.util.List;

/** 096 PUT /admin/config/datasources 请求。 */
public record DataSourceUpdateRequest(String defaultProvider, List<DataSourceConfigResponse.ProviderConfig> providers) {}

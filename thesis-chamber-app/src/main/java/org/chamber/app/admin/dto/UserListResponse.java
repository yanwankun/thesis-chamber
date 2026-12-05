package org.chamber.app.admin.dto;

import java.util.List;

/** GET /admin/users 响应体（§4.3.16-C）。 */
public record UserListResponse(List<AdminUserSummary> items, long total, int pageNo, int pageSize) { }

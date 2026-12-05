package org.chamber.app.admin.dto;

/** 管控操作响应体。 */
public record AdminActionResponse(long id, String username, String status, String statusReason) { }

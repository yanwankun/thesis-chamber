package org.chamber.app.admin.dto;

/** 094 固定注册审批策略；没有运行时开关。 */
public record RegistrationConfigResponse(boolean approvalRequired, String mode, boolean readonly) {}

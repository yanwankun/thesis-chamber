package org.chamber.app.admin.dto;

import com.fasterxml.jackson.annotation.JsonInclude;
import jakarta.validation.constraints.Size;

import java.time.LocalDateTime;

/**
 * 管理员管控通用请求体（§4.3.8）。
 * freeze 可携带 until（自动恢复时刻）；其余操作仅携带 reason。
 */
@JsonInclude(JsonInclude.Include.NON_NULL)
public record AdminActionRequest(
        @Size(max = 255, message = "原因长度须 ≤ 255")
        String reason,
        LocalDateTime until
) { }

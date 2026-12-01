package org.chamber.app.web;

import org.springframework.http.HttpStatus;

/**
 * 业务码与 HTTP 状态映射（技术方案 §4.5）。
 * 编码分段：0 成功 / 1xxx 通用 / 2xxx 认证 / 3xxx 权限 / 4xxx 业务 / 4009 系统。
 */
public enum BizCode {
    OK(0, HttpStatus.OK, "ok"),

    PARAM_INVALID(1001, HttpStatus.BAD_REQUEST, "参数校验失败"),
    INTERNAL_ERROR(1002, HttpStatus.INTERNAL_SERVER_ERROR, "内部错误"),

    ACCOUNT_UNAVAILABLE(2001, HttpStatus.FORBIDDEN, "账号不可用"),
    BAD_CREDENTIALS(2002, HttpStatus.UNAUTHORIZED, "用户名或密码错误"),
    TOKEN_STALE(2003, HttpStatus.UNAUTHORIZED, "凭证过期或版本陈旧"),
    BOOTSTRAP_INVALID(2004, HttpStatus.NOT_FOUND, "首次管理员创建入口不可用"),

    FORBIDDEN(3001, HttpStatus.FORBIDDEN, "无权限"),
    NOT_FOUND(3002, HttpStatus.NOT_FOUND, "资源不存在"),
    TARGET_NOT_USER(3003, HttpStatus.BAD_REQUEST, "目标非普通用户"),

    SELL_OVER_POSITION(4001, HttpStatus.CONFLICT, "卖出超持仓"),
    CASH_INSUFFICIENT(4002, HttpStatus.CONFLICT, "现金余额不足"),
    CURRENCY_UNSUPPORTED(4003, HttpStatus.UNPROCESSABLE_ENTITY, "币种不支持或不存在交叉汇率"),
    SNAPSHOT_IMMUTABLE(4004, HttpStatus.CONFLICT, "快照不可修改"),
    QUOTE_UNAVAILABLE(4005, HttpStatus.SERVICE_UNAVAILABLE, "行情源全失败"),
    ALREADY_REVERSED(4006, HttpStatus.CONFLICT, "该流水已被红冲"),
    SYMBOL_INVALID(4007, HttpStatus.UNPROCESSABLE_ENTITY, "标的代码无法识别"),
    ASSET_EXISTS(4008, HttpStatus.CONFLICT, "该标的已在项目池中"),
    RATE_LIMITED(4009, HttpStatus.TOO_MANY_REQUESTS, "请求过于频繁"),
    SESSION_INVALID(4010, HttpStatus.UNPROCESSABLE_ENTITY, "不在交易时段"),
    WINDOW_EXCEEDED(4011, HttpStatus.UNPROCESSABLE_ENTITY, "超出补录窗口"),
    FX_MISSING(4013, HttpStatus.UNPROCESSABLE_ENTITY, "历史汇率缺失"),
    IDEMPOTENCY_CONFLICT(4015, HttpStatus.CONFLICT, "幂等键冲突"),
    CURRENCY_EXISTS(4016, HttpStatus.CONFLICT, "币种已存在"),
    CURRENCY_IN_USE(4017, HttpStatus.CONFLICT, "币种有引用不可删除"),
    ACCOUNT_NAME_EXISTS(4018, HttpStatus.CONFLICT, "同名现金账户已存在"),
    BATCH_WINDOW_EXCEEDED(4019, HttpStatus.UNPROCESSABLE_ENTITY, "批量条目超出窗口"),
    VERSION_CONFLICT(4020, HttpStatus.CONFLICT, "版本冲突"),
    FIELD_IMMUTABLE(4021, HttpStatus.UNPROCESSABLE_ENTITY, "字段不可更正"),
    ENTRY_VOIDED(4022, HttpStatus.CONFLICT, "目标流水已作废"),
    BATCH_LIMIT(4023, HttpStatus.UNPROCESSABLE_ENTITY, "批量条目超上限"),
    BEFORE_ANCHOR(4024, HttpStatus.CONFLICT, "早于校准锚点"),
    MARKET_DATA_INCOMPLETE(4025, HttpStatus.UNPROCESSABLE_ENTITY, "重算行情不完整"),
    CALIBRATION_INVALID(4026, HttpStatus.UNPROCESSABLE_ENTITY, "校准参数非法"),
    CALIBRATION_DAY_CONFLICT(4027, HttpStatus.CONFLICT, "校准当日已有记账"),
    PUBLISH_LIMIT(4028, HttpStatus.UNPROCESSABLE_ENTITY, "发布行数超上限"),
    CALIBRATION_NOT_REVERTABLE(4029, HttpStatus.CONFLICT, "校准不可撤销"),
    FINANCIAL_DAY_CHANGED(4030, HttpStatus.CONFLICT, "财务日截止点将改变"),

    USERNAME_EXISTS(4031, HttpStatus.CONFLICT, "用户名已存在"),
    STATE_TRANSITION_INVALID(4032, HttpStatus.CONFLICT, "当前状态不允许该操作");

    private final int code;
    private final HttpStatus httpStatus;
    private final String defaultMessage;

    BizCode(int code, HttpStatus httpStatus, String defaultMessage) {
        this.code = code;
        this.httpStatus = httpStatus;
        this.defaultMessage = defaultMessage;
    }

    public int code() { return code; }
    public HttpStatus httpStatus() { return httpStatus; }
    public String defaultMessage() { return defaultMessage; }
}


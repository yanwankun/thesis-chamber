package org.chamber.app.web;

/** 带业务码和可选响应数据的业务异常；由全局异常处理器转换为统一响应包。 */
public class BizException extends RuntimeException {
    private final BizCode bizCode;
    private final transient Object data;

    public BizException(BizCode bizCode) {
        this(bizCode, bizCode.defaultMessage(), null);
    }

    public BizException(BizCode bizCode, String message) {
        this(bizCode, message, null);
    }

    public BizException(BizCode bizCode, String message, Object data) {
        super(message);
        this.bizCode = bizCode;
        this.data = data;
    }

    public BizCode bizCode() {
        return bizCode;
    }

    public Object data() {
        return data;
    }
}

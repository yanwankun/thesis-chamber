package org.chamber.portfolio.shared;

/** 领域规则被违反时抛出（技术方案 §2.6）。 */
public class DomainException extends RuntimeException {

    public DomainException(String message) {
        super(message);
    }

    public DomainException(String message, Throwable cause) {
        super(message, cause);
    }
}
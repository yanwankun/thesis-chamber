package org.chamber.portfolio.shared.domain;

/** 两级角色（技术方案 §3.3）：引导产生 ADMIN，注册产生 USER；运行时不可变更。 */
public enum UserRole {
    ADMIN,
    USER
}

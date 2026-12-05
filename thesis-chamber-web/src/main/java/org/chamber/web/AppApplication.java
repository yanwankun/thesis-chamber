package org.chamber.web;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.context.properties.ConfigurationPropertiesScan;

/**
 * 002 应用入口：仅做启动装配，不写业务规则（技术方案 §2.3 模块边界）。
 */
@SpringBootApplication(scanBasePackages = "org.chamber")
@ConfigurationPropertiesScan(basePackages = "org.chamber")
public class AppApplication {

    public static void main(String[] args) {
        SpringApplication.run(AppApplication.class, args);
    }
}

package org.chamber.infra.security;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.core.env.Environment;
import org.springframework.stereotype.Component;
import org.chamber.infra.security.JwtProperties;

/**
 * 启动自检：非 prod profile 且仍使用内置开发默认 JWT 密钥时输出显式告警。
 * prod 部署链路已由 application-prod.yml 的 ${JWT_SECRET}（无默认值）与部署脚本强制校验兜底；
 * 这里只兜住「绕过部署脚本、用非 prod profile 启动」的残留风险，提醒勿将可伪造的 .token 暴露到外网。
 */
@Component
public class JwtSecretStartupValidator implements ApplicationRunner {
    private static final Logger log = LoggerFactory.getLogger(JwtSecretStartupValidator.class);
    private static final String DEV_DEFAULT_SECRET = "local-dev-secret-must-be-at-least-32-bytes!!";

    private final JwtProperties jwtProperties;
    private final Environment environment;

    public JwtSecretStartupValidator(JwtProperties jwtProperties, Environment environment) {
        this.jwtProperties = jwtProperties;
        this.environment = environment;
    }

    @Override
    public void run(ApplicationArguments args) {
        boolean prod = java.util.List.of(environment.getActiveProfiles()).contains("prod");
        if (prod) {
            return;
        }
        String secret = jwtProperties.getSecret();
        if (secret == null || secret.isBlank() || DEV_DEFAULT_SECRET.equals(secret)) {
            log.warn("JWT 密钥使用开发默认值（profile={}）。当前环境不拒绝默认密钥，"
                    + "签发的 .token 可被伪造，请勿暴露到外网或改用 prod profile 部署。",
                    java.util.List.of(environment.getActiveProfiles()));
        }
    }
}

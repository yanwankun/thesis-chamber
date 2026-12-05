package org.chamber.web.config;

import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.EnableScheduling;

/** 启用汇率等定时任务（技术方案 §5.11-A）。 */
@Configuration
@EnableScheduling
public class SchedulingConfig {
}

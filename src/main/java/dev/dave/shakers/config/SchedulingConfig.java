package dev.dave.shakers.config;

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.EnableScheduling;

// Tests set app.scheduling.enabled=false and call the job methods directly with a fixed Clock,
// instead of waiting on a cron schedule
@Configuration
@EnableScheduling
@ConditionalOnProperty("app.scheduling.enabled")
public class SchedulingConfig {
}

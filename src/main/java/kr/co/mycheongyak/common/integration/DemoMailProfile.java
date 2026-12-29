package kr.co.mycheongyak.common.integration;

import org.springframework.context.annotation.Condition;
import org.springframework.context.annotation.ConditionContext;
import org.springframework.core.env.Environment;
import org.springframework.core.type.AnnotatedTypeMetadata;

/** 발송기와 워커 모두 demo 단독 활성화에서만 시연 메일을 처리한다. */
public final class DemoMailProfile implements Condition {
    public static boolean isActive(Environment environment) {
        String[] profiles = environment.getActiveProfiles();
        return profiles.length == 1 && "demo".equals(profiles[0]);
    }

    @Override
    public boolean matches(ConditionContext context, AnnotatedTypeMetadata metadata) {
        return isActive(context.getEnvironment());
    }
}

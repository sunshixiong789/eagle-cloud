package com.eagle.common.monolith;

import org.springframework.boot.EnvironmentPostProcessor;
import org.springframework.boot.SpringApplication;
import org.springframework.core.env.ConfigurableEnvironment;
import org.springframework.core.env.MapPropertySource;
import org.springframework.core.io.Resource;
import org.springframework.core.io.support.PathMatchingResourcePatternResolver;

import java.io.IOException;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;

/**
 * 单体模式默认环境后置处理器。
 *
 * <p>当 {@code eagle.deployment.mode=monolith} 时，按约定自动发现类路径下所有模块级国际化文件
 * （{@code classpath*:i18n/*-messages*.properties}）并合并基础 {@code messages} 写入低优先级
 * {@code spring.messages.basename}，同时设置 {@code spring.flyway.locations} 与
 * {@code spring.flyway.fail-on-missing-locations=false} 兜底，免去聚合壳手工罗列模块清单或创建空目录。
 */
public class MonolithDefaultsEnvironmentPostProcessor implements EnvironmentPostProcessor {

    static final String PROPERTY_SOURCE_NAME = "eagleMonolithDefaults";
    private static final String I18N_PATTERN = "classpath*:i18n/*-messages*.properties";

    @Override
    public void postProcessEnvironment(ConfigurableEnvironment environment, SpringApplication application) {
        if (!"monolith".equalsIgnoreCase(environment.getProperty("eagle.deployment.mode"))) {
            return;
        }
        ClassLoader classLoader = application.getClassLoader();
        Set<String> basenames = discoverI18nBasenames(classLoader);
        Map<String, Object> defaults = new LinkedHashMap<>();
        defaults.put("spring.messages.basename", String.join(",", basenames));
        defaults.put("spring.flyway.locations", "classpath:db/migration/monolith");
        defaults.put("spring.flyway.fail-on-missing-locations", "false");
        defaults.put("eagle.xxl-job.mode", "local");
        environment.getPropertySources().addLast(new MapPropertySource(PROPERTY_SOURCE_NAME, defaults));
    }

    static Set<String> discoverI18nBasenames(ClassLoader classLoader) {
        Set<String> basenames = new TreeSet<>();
        basenames.add("messages");
        PathMatchingResourcePatternResolver resolver = new PathMatchingResourcePatternResolver(classLoader);
        try {
            Resource[] resources = resolver.getResources(I18N_PATTERN);
            for (Resource resource : resources) {
                String filename = resource.getFilename();
                if (filename == null) {
                    continue;
                }
                int marker = filename.indexOf("-messages");
                if (marker > 0) {
                    basenames.add("i18n/" + filename.substring(0, marker + "-messages".length()));
                }
            }
        } catch (IOException ex) {
            throw new IllegalStateException("Failed to scan monolith i18n message bundles", ex);
        }
        return basenames;
    }
}

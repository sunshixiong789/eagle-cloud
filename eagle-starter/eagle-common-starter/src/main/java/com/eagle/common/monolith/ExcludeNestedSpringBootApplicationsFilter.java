package com.eagle.common.monolith;

import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.core.type.classreading.MetadataReader;
import org.springframework.core.type.classreading.MetadataReaderFactory;
import org.springframework.core.type.filter.TypeFilter;

import java.io.IOException;

/**
 * 供聚合单体启动类的 {@code @ComponentScan(excludeFilters = ...)} 使用的通用排除过滤器。
 *
 * <p>自动排除被扫描包下来自各个微服务模块自身的 {@link SpringBootApplication} 启动类，
 * 免除在聚合壳中逐一硬编码各服务主类名。
 */
public class ExcludeNestedSpringBootApplicationsFilter implements TypeFilter {

    private static final String SPRING_BOOT_APPLICATION = SpringBootApplication.class.getName();

    @Override
    public boolean match(MetadataReader metadataReader, MetadataReaderFactory metadataReaderFactory)
            throws IOException {
        return metadataReader.getAnnotationMetadata().hasAnnotation(SPRING_BOOT_APPLICATION);
    }
}

package com.eagle.system.contract;

import com.eagle.openapi.config.EagleOpenApiAutoConfiguration;
import com.eagle.openapi.contract.ErrorCodeContractExporter;
import com.eagle.openapi.contract.OpenApiContractNormalizer;
import io.swagger.v3.oas.models.servers.Server;
import org.mockito.Mockito;
import org.springdoc.core.configuration.SpringDocConfiguration;
import org.springdoc.core.configuration.SpringDocPageableConfiguration;
import org.springdoc.core.configuration.SpringDocSecurityConfiguration;
import org.springdoc.core.configuration.SpringDocSortConfiguration;
import org.springdoc.core.customizers.OpenApiCustomizer;
import org.springdoc.core.properties.SpringDocConfigProperties;
import org.springdoc.webmvc.core.configuration.SpringDocWebMvcConfiguration;
import org.springframework.beans.factory.config.BeanDefinition;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.ClassPathScanningCandidateComponentProvider;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Import;
import org.springframework.core.env.MapPropertySource;
import org.springframework.core.type.filter.AnnotationTypeFilter;
import org.springframework.mock.web.MockServletContext;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.context.support.AnnotationConfigWebApplicationContext;
import org.springframework.web.servlet.config.annotation.EnableWebMvc;

import java.lang.reflect.Constructor;
import java.lang.reflect.Modifier;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * 离线导出 {@code eagle-system-service} OpenAPI 契约与错误码清单（不依赖数据库、Redis、Consul 或网关）。
 */
final class OpenApiContractExporter {

    static final String SERVICE_ALIAS = "system";
    static final String OPENAPI_FILE = "system.openapi.json";
    static final String ERROR_CODES_FILE = "system-error-codes.json";

    private OpenApiContractExporter() {
    }

    static String exportOpenApiJson() throws Exception {
        try (AnnotationConfigWebApplicationContext context = new AnnotationConfigWebApplicationContext()) {
            context.setServletContext(new MockServletContext());
            context.getEnvironment().getPropertySources().addFirst(new MapPropertySource("openapi-export", Map.of(
                    "eagle.openapi.title", "Eagle System Service API",
                    "eagle.openapi.version", "v1.0.0",
                    "springdoc.api-docs.enabled", "true",
                    "springdoc.api-docs.path", "/v3/api-docs"
            )));
            context.register(OfflineOpenApiConfig.class);

            List<Class<?>> controllers = discoverRestControllers("com.eagle.system");
            // EagleSystemApplication 启用了 @EnableEagleAuditLogController
            try {
                Class<?> auditController = Class.forName("com.eagle.audit.interfaces.controller.AuditLogController");
                if (!controllers.contains(auditController)) {
                    controllers.add(auditController);
                }
            } catch (ClassNotFoundException ignored) {
                // ignore
            }
            controllers.sort(Comparator.comparing(Class::getName));

            context.addBeanFactoryPostProcessor(beanFactory -> {
                for (Class<?> controllerClass : controllers) {
                    try {
                        beanFactory.registerSingleton(controllerClass.getName(), instantiateWithMocks(controllerClass));
                    } catch (ReflectiveOperationException ex) {
                        throw new IllegalStateException("实例化控制器失败: " + controllerClass.getName(), ex);
                    }
                }
            });

            context.refresh();
            MockMvc mockMvc = MockMvcBuilders.webAppContextSetup(context).build();
            String rawJson = mockMvc.perform(get("/v3/api-docs"))
                    .andExpect(status().isOk())
                    .andReturn()
                    .getResponse()
                    .getContentAsString();
            return OpenApiContractNormalizer.normalize(rawJson);
        }
    }

    static String exportErrorCodesJson() {
        var entries = ErrorCodeContractExporter.scan("com.eagle");
        return ErrorCodeContractExporter.toJson(entries);
    }

    public static void main(String[] args) throws Exception {
        Path outputDir = Files.createDirectories(Path.of(args[0]));
        Files.writeString(outputDir.resolve(OPENAPI_FILE), exportOpenApiJson());
        Files.writeString(outputDir.resolve(ERROR_CODES_FILE), exportErrorCodesJson());
    }

    private static List<Class<?>> discoverRestControllers(String basePackage) throws ClassNotFoundException {
        ClassPathScanningCandidateComponentProvider scanner =
                new ClassPathScanningCandidateComponentProvider(false);
        scanner.addIncludeFilter(new AnnotationTypeFilter(RestController.class));

        List<Class<?>> controllers = new ArrayList<>();
        for (BeanDefinition bd : scanner.findCandidateComponents(basePackage)) {
            String className = bd.getBeanClassName();
            if (className == null) {
                continue;
            }
            Class<?> clazz = Class.forName(className);
            if (!clazz.isAnnotationPresent(RestControllerAdvice.class)
                    && !Modifier.isAbstract(clazz.getModifiers())) {
                controllers.add(clazz);
            }
        }
        controllers.sort(Comparator.comparing(Class::getName));
        return controllers;
    }

    private static Object instantiateWithMocks(Class<?> clazz) throws ReflectiveOperationException {
        Constructor<?>[] constructors = clazz.getDeclaredConstructors();
        Constructor<?> target = constructors[0];
        for (Constructor<?> ctor : constructors) {
            if (ctor.getParameterCount() > target.getParameterCount()) {
                target = ctor;
            }
        }
        target.setAccessible(true);
        Class<?>[] paramTypes = target.getParameterTypes();
        Object[] args = new Object[paramTypes.length];
        for (int i = 0; i < paramTypes.length; i++) {
            args[i] = defaultValueFor(paramTypes[i]);
        }
        return target.newInstance(args);
    }

    private static Object defaultValueFor(Class<?> type) {
        if (type == boolean.class || type == Boolean.class) {
            return false;
        }
        if (type == int.class || type == Integer.class) {
            return 0;
        }
        if (type == long.class || type == Long.class) {
            return 0L;
        }
        if (type == double.class || type == Double.class) {
            return 0.0d;
        }
        if (type == String.class) {
            return "";
        }
        if (type.isEnum()) {
            Object[] constants = type.getEnumConstants();
            return constants != null && constants.length > 0 ? constants[0] : null;
        }
        if (Modifier.isFinal(type.getModifiers()) && type.isRecord()) {
            try {
                return instantiateWithMocks(type);
            } catch (ReflectiveOperationException ignored) {
                return null;
            }
        }
        return Mockito.mock(type);
    }

    @Configuration(proxyBeanMethods = false)
    @EnableWebMvc
    @org.springframework.boot.context.properties.EnableConfigurationProperties(SpringDocConfigProperties.class)
    @Import({
            SpringDocConfiguration.class,
            SpringDocPageableConfiguration.class,
            SpringDocSortConfiguration.class,
            SpringDocSecurityConfiguration.class,
            SpringDocWebMvcConfiguration.class,
            EagleOpenApiAutoConfiguration.class
    })
    static class OfflineOpenApiConfig {

        @Bean
        OpenApiCustomizer gatewayServerPrefixCustomizer() {
            return openApi -> openApi.servers(List.of(
                    new Server().url("/" + SERVICE_ALIAS).description("Via gateway")));
        }
    }
}

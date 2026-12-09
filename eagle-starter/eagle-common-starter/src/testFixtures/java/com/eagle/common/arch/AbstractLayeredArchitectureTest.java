package com.eagle.common.arch;

import com.eagle.common.exception.ErrorCode;
import com.tngtech.archunit.core.domain.JavaAnnotation;
import com.tngtech.archunit.core.domain.JavaClass;
import com.tngtech.archunit.core.domain.JavaClasses;
import com.tngtech.archunit.core.domain.JavaField;
import com.tngtech.archunit.core.domain.JavaMethod;
import com.tngtech.archunit.core.domain.JavaModifier;
import com.tngtech.archunit.core.domain.JavaParameter;
import com.tngtech.archunit.core.importer.ClassFileImporter;
import com.tngtech.archunit.core.importer.ImportOption;
import com.tngtech.archunit.lang.ArchCondition;
import com.tngtech.archunit.lang.ArchRule;
import com.tngtech.archunit.lang.ConditionEvents;
import com.tngtech.archunit.lang.SimpleConditionEvent;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.io.Reader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Properties;
import java.util.Set;
import java.util.TreeSet;
import java.util.concurrent.ConcurrentHashMap;
import java.util.stream.Collectors;

import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.classes;
import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.fields;
import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.methods;
import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noClasses;

/**
 * 业务服务共用的 DDD 分层与工程约束验证基类（ArchUnit）。
 * <p>
 * 依赖方向: {@code interfaces -> application -> domain <- infrastructure}。
 * 不设冻结基线：任何违例都直接让测试失败。
 */
public abstract class AbstractLayeredArchitectureTest {

    private static final String ENTITY = "jakarta.persistence.Entity";
    private static final String ENUMERATED = "jakarta.persistence.Enumerated";
    private static final String TABLE = "jakarta.persistence.Table";
    private static final String JOIN_COLUMN = "jakarta.persistence.JoinColumn";
    private static final String PRIMARY_KEY_JOIN_COLUMN = "jakarta.persistence.PrimaryKeyJoinColumn";
    private static final String MAP_KEY_JOIN_COLUMN = "jakarta.persistence.MapKeyJoinColumn";
    private static final String COLLECTION_TABLE = "jakarta.persistence.CollectionTable";
    private static final String JOIN_TABLE = "jakarta.persistence.JoinTable";
    private static final String TENANT_ID = "org.hibernate.annotations.TenantId";
    private static final String AGGREGATE_ROOT = "com.eagle.datajpa.base.BaseAggregateRoot";
    private static final String ASSIGNED_ID_AGGREGATE_ROOT = "com.eagle.datajpa.base.AssignedIdAggregateRoot";
    private static final String AUDITABLE_ENTITY = "com.eagle.datajpa.base.AuditableEntity";
    private static final String TENANT_AGGREGATE_ROOT = "com.eagle.datajpa.base.TenantBaseAggregateRoot";
    private static final String TENANT_AUDITABLE_ENTITY = "com.eagle.datajpa.base.TenantAuditableEntity";
    private static final String TENANT_BASE_ENTITY = "com.eagle.datajpa.base.TenantBaseEntity";
    private static final String DATA_JPA_BASE_PACKAGE = "com.eagle.datajpa.base";
    private static final String SPRING_VALUE = "org.springframework.beans.factory.annotation.Value";
    private static final String PRE_AUTHORIZE = "org.springframework.security.access.prepost.PreAuthorize";

    private static final Set<String> SINGLE_JOIN_ANNOTATIONS = Set.of(
            JOIN_COLUMN, PRIMARY_KEY_JOIN_COLUMN, MAP_KEY_JOIN_COLUMN
    );

    private static final ConcurrentHashMap<String, JavaClasses> CLASSES_BY_PACKAGE = new ConcurrentHashMap<>();

    private final JavaClasses classes;

    protected AbstractLayeredArchitectureTest(String basePackage) {
        this.classes = CLASSES_BY_PACKAGE.computeIfAbsent(basePackage, pkg -> new ClassFileImporter()
                .withImportOption(ImportOption.Predefined.DO_NOT_INCLUDE_TESTS)
                .importPackages(pkg));
    }

    protected void check(ArchRule rule) {
        rule.check(classes);
    }

    @Nested
    @DisplayName("依赖方向")
    class DependencyDirection {

        @Test
        @DisplayName("domain 层不得依赖 application / interfaces / infrastructure")
        void domainShouldNotDependOnOuterLayers() {
            check(noClasses().that().resideInAPackage("..domain..")
                    .should().dependOnClassesThat()
                    .resideInAnyPackage("..application..", "..interfaces..", "..infrastructure..")
                    .because("领域层必须保持稳定,不能反向依赖外层(见 rules/02-architecture.md)"));
        }

        @Test
        @DisplayName("interfaces 层不得直接依赖 infrastructure")
        void interfacesShouldNotDependOnInfrastructure() {
            check(noClasses().that().resideInAPackage("..interfaces..")
                    .should().dependOnClassesThat().resideInAPackage("..infrastructure..")
                    .because("Controller 应经 application 编排,不直接触碰基础设施实现"));
        }

        @Test
        @DisplayName("application 层不得直接依赖 infrastructure")
        void applicationShouldNotDependOnInfrastructure() {
            check(noClasses().that().resideInAPackage("..application..")
                    .should().dependOnClassesThat().resideInAPackage("..infrastructure..")
                    .because("应用层应依赖领域端口或应用内支持类，不得反向依赖基础设施实现")
                    .allowEmptyShould(true));
        }

        @Test
        @DisplayName("application 层不得反向依赖 interfaces")
        void applicationShouldNotDependOnInterfaces() {
            check(noClasses().that().resideInAPackage("..application..")
                    .should().dependOnClassesThat().resideInAPackage("..interfaces..")
                    .because("依赖方向必须保持 interfaces -> application -> domain <- infrastructure，应用层应使用自身 command/dto 或领域对象")
                    .allowEmptyShould(true));
        }

        @Test
        @DisplayName("domain 层不得依赖 Web / Servlet 框架")
        void domainShouldNotDependOnWebFramework() {
            check(noClasses().that().resideInAPackage("..domain..")
                    .should().dependOnClassesThat()
                    .resideInAnyPackage("org.springframework.web..", "jakarta.servlet..")
                    .because("领域模型不应与传输层耦合"));
        }

        @Test
        @DisplayName("生产代码不得引入 WebFlux / Reactor 响应式依赖")
        void shouldNotDependOnWebFluxOrReactor() {
            check(noClasses().should().dependOnClassesThat()
                    .resideInAnyPackage(
                            "org.springframework.web.reactive..",
                            "org.springframework.web.server..",
                            "reactor.core.publisher..")
                    .because("全仓已收敛为 Servlet/WebMVC + Java 25 虚拟线程（见 rules/06-boot4.md）"));
        }
    }

    @Nested
    @DisplayName("聚合根与实体")
    class AggregateRules {

        @Test
        @DisplayName("领域模型不得暴露 public setter")
        void domainModelsShouldNotExposeSetters() {
            check(classes().that().areAssignableTo(AGGREGATE_ROOT)
                    .or().areAssignableTo(ASSIGNED_ID_AGGREGATE_ROOT)
                    .or().areAssignableTo(AUDITABLE_ENTITY)
                    .should(new ArchCondition<JavaClass>("不含 public setXxx 方法") {
                        @Override
                        public void check(JavaClass item, ConditionEvents events) {
                            item.getMethods().stream()
                                    .filter(m -> m.getName().startsWith("set")
                                            && m.getModifiers().contains(JavaModifier.PUBLIC))
                                    .forEach(m -> events.add(SimpleConditionEvent
                                            .violated(m, m.getFullName() + " 是 public setter")));
                        }
                    })
                    .because("聚合根和独立实体通过业务方法改状态;子实体按 rules/00-core.md 允许 @Setter")
                    .allowEmptyShould(true));
        }

        @Test
        @DisplayName("@Enumerated 字段必须用 EnumType.STRING")
        void enumFieldsShouldUseStringType() {
            check(fields().that().areAnnotatedWith(ENUMERATED)
                    .should(new ArchCondition<JavaField>("标注 EnumType.STRING") {
                        @Override
                        public void check(JavaField item, ConditionEvents events) {
                            // 未显式指定 value 时默认 ORDINAL,同样违规
                            String value = item.tryGetAnnotationOfType(ENUMERATED)
                                    .map(a -> String.valueOf(a.getProperties().get("value")))
                                    .orElse("ORDINAL");
                            if (!value.contains("STRING")) {
                                events.add(SimpleConditionEvent.violated(item,
                                        item.getFullName() + " 用了 " + value + ",应为 STRING"));
                            }
                        }
                    })
                    .because("默认 ORDINAL 会让枚举重排后历史数据语义错乱(见 rules/04-data.md)")
                    .allowEmptyShould(true));
        }

        @Test
        @DisplayName("禁止创建物理外键（必须显式 ConstraintMode.NO_CONSTRAINT）")
        void shouldNotCreatePhysicalForeignKeys() {
            check(classes().should(new ArchCondition<JavaClass>("不包含会生成物理外键的 JPA 关联注解") {
                @Override
                public void check(JavaClass item, ConditionEvents events) {
                    for (JavaField field : item.getFields()) {
                        checkForeignKeyAnnotations(field.getFullName(), field.getAnnotations(), events);
                    }
                    for (JavaMethod method : item.getMethods()) {
                        checkForeignKeyAnnotations(method.getFullName(), method.getAnnotations(), events);
                    }
                }
            }).because("所有表禁止物理外键,需声明 foreignKey = @ForeignKey(ConstraintMode.NO_CONSTRAINT) (见 rules/04-data.md)"));
        }

        @Test
        @DisplayName("实体 @Index 索引名必须全局唯一")
        void tableIndexNamesShouldBeGloballyUnique() {
            Map<String, List<String>> indexOwners = new LinkedHashMap<>();
            for (JavaClass item : classes) {
                item.tryGetAnnotationOfType(TABLE).ifPresent(tableAnn -> {
                    for (JavaAnnotation<?> idxAnn : extractAnnotationArray(tableAnn.getProperties().get("indexes"))) {
                        Object rawName = idxAnn.getProperties().get("name");
                        if (rawName != null) {
                            String name = String.valueOf(rawName).trim();
                            if (!name.isEmpty()) {
                                indexOwners.computeIfAbsent(name.toLowerCase(Locale.ROOT), k -> new ArrayList<>())
                                        .add(item.getName() + " (@Index name=\"" + name + "\")");
                            }
                        }
                    }
                });
            }
            List<String> duplicates = indexOwners.entrySet().stream()
                    .filter(e -> e.getValue().size() > 1)
                    .map(e -> e.getKey() + " -> " + String.join(", ", e.getValue()))
                    .toList();
            if (!duplicates.isEmpty()) {
                Assertions.fail("发现重名 JPA @Index（跨 DB 会导致启动失败）:\n  - "
                        + String.join("\n  - ", duplicates));
            }
        }

        @Test
        @DisplayName("实体不得暴露 public setTenantId 方法")
        void entitiesShouldNotExposePublicTenantIdSetter() {
            check(classes().that().areAnnotatedWith(ENTITY)
                    .should(new ArchCondition<JavaClass>("不含 public setTenantId 方法") {
                        @Override
                        public void check(JavaClass item, ConditionEvents events) {
                            item.getMethods().stream()
                                    .filter(m -> "setTenantId".equals(m.getName())
                                            && m.getModifiers().contains(JavaModifier.PUBLIC))
                                    .forEach(m -> events.add(SimpleConditionEvent
                                            .violated(m, m.getFullName() + " 暴露了 public setTenantId")));
                        }
                    })
                    .because("租户归属由 Hibernate @TenantId 与 TenantEntityGuard @PrePersist 守卫自动管理，禁止业务层直接修改")
                    .allowEmptyShould(true));
        }

        @Test
        @DisplayName("租户基类子类不得重复声明 tenantId 字段，且业务实体应继承租户基类而非手写 @TenantId")
        void tenantEntitiesShouldUseTenantBaseSuperclassesSafely() {
            check(classes().that().areAssignableTo(TENANT_AGGREGATE_ROOT)
                    .or().areAssignableTo(TENANT_AUDITABLE_ENTITY)
                    .or().areAssignableTo(TENANT_BASE_ENTITY)
                    .should(new ArchCondition<JavaClass>("不在子类遮蔽父类 tenantId 字段") {
                        @Override
                        public void check(JavaClass item, ConditionEvents events) {
                            if (DATA_JPA_BASE_PACKAGE.equals(item.getPackageName())) {
                                return;
                            }
                            item.getFields().stream()
                                    .filter(f -> "tenantId".equals(f.getName()))
                                    .forEach(f -> events.add(SimpleConditionEvent
                                            .violated(f, f.getFullName() + " 遮蔽了父类 Tenant* 基类的 tenantId 字段")));
                        }
                    })
                    .because("tenantId 字段与 @PrePersist fail-closed 守卫统一由 Tenant* 基类提供")
                    .allowEmptyShould(true));

            check(fields().that().areAnnotatedWith(TENANT_ID)
                    .and().areDeclaredInClassesThat().resideOutsideOfPackage(DATA_JPA_BASE_PACKAGE + "..")
                    .should(new ArchCondition<JavaField>("继承 Tenant* 基类而不是手写 @TenantId") {
                        @Override
                        public void check(JavaField item, ConditionEvents events) {
                            events.add(SimpleConditionEvent.violated(item,
                                    item.getFullName() + " 手写了 @TenantId，请改为继承 TenantBaseAggregateRoot / TenantAuditableEntity / TenantBaseEntity"));
                        }
                    })
                    .because("统一使用 TenantBaseAggregateRoot / TenantAuditableEntity / TenantBaseEntity 以启用 TenantEntityGuard 写保护")
                    .allowEmptyShould(true));
        }
    }

    @Nested
    @DisplayName("组件职责")
    class ComponentResponsibility {

        @Test
        @DisplayName("Mapper 不得依赖 Repository")
        void mappersShouldNotDependOnRepositories() {
            check(noClasses().that().resideInAPackage("..application.mapper..")
                    .should().dependOnClassesThat().haveSimpleNameEndingWith("Repository")
                    .because("Mapper 只做字段映射,不做跨聚合查询(见 rules/02-architecture.md)")
                    .allowEmptyShould(true));
        }

        @Test
        @DisplayName("禁止使用 BeanUtils 反射拷贝")
        void shouldNotUseBeanUtils() {
            check(noClasses().should().dependOnClassesThat()
                    .haveFullyQualifiedName("org.springframework.beans.BeanUtils")
                    .because("禁止反射式映射,用 record 静态工厂或 @Component Mapper(见 rules/02-architecture.md)"));
        }

        @Test
        @DisplayName("应用服务命名为 XxxApplicationService")
        void applicationServicesShouldBeNamedCorrectly() {
            check(classes().that().resideInAPackage("..application.service..")
                    .and().areNotNestedClasses()
                    .and().doNotHaveSimpleName("package-info")
                    .should().haveSimpleNameEndingWith("ApplicationService")
                    .because("见 rules/00-core.md 的 DDD 命名约定")
                    .allowEmptyShould(true));
        }

        @Test
        @DisplayName("Controller 不得捕获异常")
        void controllersShouldNotCatchExceptions() {
            check(methods().that().areDeclaredInClassesThat().haveSimpleNameEndingWith("Controller")
                    .should(new ArchCondition<JavaMethod>("不出现 try-catch") {
                        @Override
                        public void check(JavaMethod item, ConditionEvents events) {
                            if (!item.getTryCatchBlocks().isEmpty()) {
                                events.add(SimpleConditionEvent.violated(item,
                                        item.getFullName() + " 含 try-catch"));
                            }
                        }
                    })
                    .because("Controller 只做入参校验和响应封装,异常交给全局处理器(见 rules/03-api-error.md)")
                    .allowEmptyShould(true));
        }
    }

    @Nested
    @DisplayName("配置与权限声明")
    class ConfigAndSecurity {

        @Test
        @DisplayName("禁止使用 @Value(\"${...}\") 注入配置")
        void shouldNotUseValueAnnotationForPropertyInjection() {
            check(classes().should(new ArchCondition<JavaClass>("不使用 @Value(\"${...}\") 注入配置") {
                @Override
                public void check(JavaClass item, ConditionEvents events) {
                    item.getFields().forEach(f -> checkValueAnnotations(f.getFullName(), f.getAnnotations(), events));
                    item.getConstructors().forEach(c -> {
                        checkValueAnnotations(c.getFullName(), c.getAnnotations(), events);
                        for (JavaParameter param : c.getParameters()) {
                            checkValueAnnotations(c.getFullName() + " param", param.getAnnotations(), events);
                        }
                    });
                    item.getMethods().forEach(m -> {
                        checkValueAnnotations(m.getFullName(), m.getAnnotations(), events);
                        for (JavaParameter param : m.getParameters()) {
                            checkValueAnnotations(m.getFullName() + " param", param.getAnnotations(), events);
                        }
                    });
                }
            }).because("配置注入统一使用 @ConfigurationProperties（见 rules/00-core.md）"));
        }

        @Test
        @DisplayName("禁止冗余或无效的 @PreAuthorize(\"isAuthenticated()\" / \"permitAll()\")")
        void shouldNotUseRedundantOrInvalidPreAuthorize() {
            check(classes().should(new ArchCondition<JavaClass>("不使用冗余或无效的 @PreAuthorize") {
                @Override
                public void check(JavaClass item, ConditionEvents events) {
                    checkPreAuthorizeAnnotations(item.getName(), item.getAnnotations(), events);
                    item.getMethods().forEach(m ->
                            checkPreAuthorizeAnnotations(m.getFullName(), m.getAnnotations(), events));
                }
            }).because("filter chain 已默认 authenticated()，公开路径应配在 permit-paths（见 rules/03-api-error.md）"));
        }
    }

    @Nested
    @DisplayName("契约与国际化")
    class ContractAndI18n {

        @Test
        @DisplayName("同一服务内 ErrorCode 数字码不得重复")
        void errorCodesShouldBeUniqueWithinService() {
            Map<Integer, List<String>> codeOwners = new LinkedHashMap<>();
            for (JavaClass item : classes) {
                if (item.isEnum() && item.isAssignableTo(ErrorCode.class) && !item.isAnonymousClass()) {
                    try {
                        Class<?> runtimeClass = Class.forName(item.getName());
                        Object[] constants = runtimeClass.getEnumConstants();
                        if (constants != null) {
                            for (Object constant : constants) {
                                ErrorCode ec = (ErrorCode) constant;
                                codeOwners.computeIfAbsent(ec.getCode(), k -> new ArrayList<>())
                                        .add(runtimeClass.getSimpleName() + "." + ((Enum<?>) constant).name());
                            }
                        }
                    } catch (ClassNotFoundException e) {
                        Assertions.fail("无法加载 ErrorCode 枚举类: " + item.getName(), e);
                    }
                }
            }
            List<String> duplicates = codeOwners.entrySet().stream()
                    .filter(e -> e.getValue().size() > 1)
                    .map(e -> e.getKey() + " -> " + String.join(", ", e.getValue()))
                    .toList();
            if (!duplicates.isEmpty()) {
                Assertions.fail("发现重复 ErrorCode 数字码:\n  - " + String.join("\n  - ", duplicates));
            }
        }

        @Test
        @DisplayName("双语 i18n 资源文件（messages_zh_CN / messages_en 与 i18n/*-messages）key 必须一致")
        void i18nMessageFilesShouldHaveMatchingKeys() throws IOException {
            assertI18nPairMatches(
                    Paths.get("src/main/resources/messages_zh_CN.properties"),
                    Paths.get("src/main/resources/messages_en.properties"));

            Path i18nDir = Paths.get("src/main/resources/i18n");
            if (!Files.isDirectory(i18nDir)) {
                return;
            }
            Set<String> prefixes = new TreeSet<>();
            try (var stream = Files.list(i18nDir)) {
                for (Path file : stream.toList()) {
                    if (!Files.isRegularFile(file)) {
                        continue;
                    }
                    String name = file.getFileName().toString();
                    if (name.endsWith("-messages_zh_CN.properties")) {
                        prefixes.add(name.substring(0, name.length() - "-messages_zh_CN.properties".length()));
                    } else if (name.endsWith("-messages_en.properties")) {
                        prefixes.add(name.substring(0, name.length() - "-messages_en.properties".length()));
                    }
                }
            }
            for (String prefix : prefixes) {
                assertI18nPairMatches(
                        i18nDir.resolve(prefix + "-messages_zh_CN.properties"),
                        i18nDir.resolve(prefix + "-messages_en.properties"));
            }
        }

        private void assertI18nPairMatches(Path zhPath, Path enPath) throws IOException {
            boolean zhExists = Files.exists(zhPath);
            boolean enExists = Files.exists(enPath);
            if (!zhExists && !enExists) {
                return;
            }
            if (zhExists != enExists) {
                Assertions.fail("i18n 文件必须成对存在: " + zhPath + " (" + zhExists + "), "
                        + enPath + " (" + enExists + ")");
            }
            Set<String> zhKeys = loadPropertyKeys(zhPath);
            Set<String> enKeys = loadPropertyKeys(enPath);

            Set<String> missingInEn = new TreeSet<>(zhKeys);
            missingInEn.removeAll(enKeys);
            Set<String> missingInZh = new TreeSet<>(enKeys);
            missingInZh.removeAll(zhKeys);

            if (!missingInEn.isEmpty() || !missingInZh.isEmpty()) {
                Assertions.fail("双语 i18n key 不一致:\n  " + enPath + " 缺失: "
                        + missingInEn + "\n  " + zhPath + " 缺失: " + missingInZh);
            }
        }
    }

    private static void checkValueAnnotations(
            String owner, Collection<? extends JavaAnnotation<?>> annotations, ConditionEvents events) {
        for (JavaAnnotation<?> ann : annotations) {
            if (SPRING_VALUE.equals(ann.getRawType().getName())) {
                Object raw = ann.getProperties().get("value");
                if (raw != null && String.valueOf(raw).contains("${")) {
                    events.add(SimpleConditionEvent.violated(ann,
                            owner + " 使用了 @Value(\"" + raw + "\")"));
                }
            }
        }
    }

    private static void checkPreAuthorizeAnnotations(
            String owner, Collection<? extends JavaAnnotation<?>> annotations, ConditionEvents events) {
        for (JavaAnnotation<?> ann : annotations) {
            if (PRE_AUTHORIZE.equals(ann.getRawType().getName())) {
                Object raw = ann.getProperties().get("value");
                if (raw != null) {
                    String normalized = String.valueOf(raw).replaceAll("\\s+", "");
                    if ("isAuthenticated()".equals(normalized) || "permitAll()".equals(normalized)) {
                        events.add(SimpleConditionEvent.violated(ann,
                                owner + " 使用了禁止的 @PreAuthorize(\"" + raw + "\")"));
                    }
                }
            }
        }
    }

    private static void checkForeignKeyAnnotations(
            String owner, Collection<? extends JavaAnnotation<?>> annotations, ConditionEvents events) {
        for (JavaAnnotation<?> ann : annotations) {
            String annType = ann.getRawType().getName();
            if (SINGLE_JOIN_ANNOTATIONS.contains(annType)) {
                if (!hasNoConstraintForeignKey(ann, "foreignKey")) {
                    events.add(SimpleConditionEvent.violated(ann,
                            owner + " 上的 @" + ann.getRawType().getSimpleName()
                                    + " 缺少 foreignKey = @ForeignKey(ConstraintMode.NO_CONSTRAINT)"));
                }
            } else if (COLLECTION_TABLE.equals(annType)) {
                boolean topLevelOk = hasNoConstraintForeignKey(ann, "foreignKey");
                List<JavaAnnotation<?>> joinColumns = extractAnnotationArray(ann.getProperties().get("joinColumns"));
                boolean joinColumnsOk = !joinColumns.isEmpty()
                        && joinColumns.stream().allMatch(jc -> hasNoConstraintForeignKey(jc, "foreignKey"));
                if (!topLevelOk && !joinColumnsOk) {
                    events.add(SimpleConditionEvent.violated(ann,
                            owner + " 上的 @CollectionTable 缺少 NO_CONSTRAINT 外键声明"));
                }
            } else if (JOIN_TABLE.equals(annType)) {
                List<JavaAnnotation<?>> joinCols = extractAnnotationArray(ann.getProperties().get("joinColumns"));
                boolean forwardOk = hasNoConstraintForeignKey(ann, "foreignKey")
                        || (!joinCols.isEmpty()
                        && joinCols.stream().allMatch(jc -> hasNoConstraintForeignKey(jc, "foreignKey")));
                List<JavaAnnotation<?>> inverseCols = extractAnnotationArray(
                        ann.getProperties().get("inverseJoinColumns"));
                boolean inverseOk = hasNoConstraintForeignKey(ann, "inverseForeignKey")
                        || (!inverseCols.isEmpty()
                        && inverseCols.stream().allMatch(jc -> hasNoConstraintForeignKey(jc, "foreignKey")));
                if (!forwardOk || !inverseOk) {
                    events.add(SimpleConditionEvent.violated(ann,
                            owner + " 上的 @JoinTable 正向或反向缺少 NO_CONSTRAINT 外键声明"));
                }
            }
        }
    }

    private static boolean hasNoConstraintForeignKey(JavaAnnotation<?> ann, String propertyName) {
        Object fkObj = ann.getProperties().get(propertyName);
        if (fkObj instanceof JavaAnnotation<?> fkAnn) {
            Object valueObj = fkAnn.getProperties().get("value");
            return valueObj != null && String.valueOf(valueObj).contains("NO_CONSTRAINT");
        }
        return false;
    }

    private static List<JavaAnnotation<?>> extractAnnotationArray(Object raw) {
        if (raw == null) {
            return List.of();
        }
        List<JavaAnnotation<?>> result = new ArrayList<>();
        if (raw instanceof Object[] array) {
            for (Object item : array) {
                if (item instanceof JavaAnnotation<?> ja) {
                    result.add(ja);
                }
            }
        } else if (raw instanceof Collection<?> col) {
            for (Object item : col) {
                if (item instanceof JavaAnnotation<?> ja) {
                    result.add(ja);
                }
            }
        }
        return result;
    }

    private static Set<String> loadPropertyKeys(Path path) throws IOException {
        Properties props = new Properties();
        try (Reader reader = Files.newBufferedReader(path, StandardCharsets.UTF_8)) {
            props.load(reader);
        }
        return props.stringPropertyNames().stream().collect(Collectors.toCollection(TreeSet::new));
    }
}

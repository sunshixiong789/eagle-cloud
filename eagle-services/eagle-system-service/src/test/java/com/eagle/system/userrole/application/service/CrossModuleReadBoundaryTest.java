package com.eagle.system.userrole.application.service;

import com.eagle.system.EagleSystemApplication;
import com.eagle.system.tenant.query.TenantMembershipQuery;
import com.tngtech.archunit.core.domain.JavaClasses;
import com.tngtech.archunit.core.importer.ClassFileImporter;
import com.tngtech.archunit.core.importer.ImportOption;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.regex.Pattern;

import static org.assertj.core.api.Assertions.assertThat;

class CrossModuleReadBoundaryTest {

    private static final String BASE = EagleSystemApplication.class.getPackageName() + ".";
    private static final Pattern QUERY = Pattern.compile(Pattern.quote(BASE) + "([^.]+)\\.query(?:\\..*)?");

    @Test
    @DisplayName("跨模块查询只能由下游基础设施适配器引用，包括初始化路径")
    void shouldKeepForeignQueriesInsideAdaptersWhenImportingSystemModules() {
        var classes = new ClassFileImporter().withImportOption(ImportOption.Predefined.DO_NOT_INCLUDE_TESTS)
                .importPackages(EagleSystemApplication.class.getPackageName());
        assertThat(classes).isNotEmpty();
        assertThat(violations(classes)).isEmpty();
    }

    @Test
    @DisplayName("应用服务直接依赖上游成员查询时门禁必须拦截")
    void shouldRejectApplicationServiceWhenItDirectlyImportsTenantQuery() {
        var classes = new ClassFileImporter().importClasses(InvalidRead.class);
        assertThat(violations(classes)).anyMatch(item -> item.contains("InvalidRead")
                && item.contains("TenantMembershipQuery"));
    }

    private static List<String> violations(JavaClasses classes) {
        return classes.stream().flatMap(type -> type.getDirectDependenciesFromSelf().stream())
                .filter(dependency -> {
                    var origin = dependency.getOriginClass().getPackageName();
                    var target = QUERY.matcher(dependency.getTargetClass().getPackageName());
                    if (!target.matches()) {
                        return false;
                    }
                    String module = origin.startsWith(BASE) ? origin.substring(BASE.length()).split("\\.")[0] : "";
                    return !module.equals(target.group(1))
                            && !(origin + ".").startsWith(BASE + module + ".infrastructure.adapter.");
                })
                .map(Object::toString).toList();
    }

    private record InvalidRead(TenantMembershipQuery query) {}
}

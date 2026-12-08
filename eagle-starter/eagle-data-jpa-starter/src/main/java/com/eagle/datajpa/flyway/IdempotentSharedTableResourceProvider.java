package com.eagle.datajpa.flyway;

import org.flywaydb.core.api.ResourceProvider;
import org.flywaydb.core.api.resource.LoadableResource;
import org.jspecify.annotations.Nullable;
import org.springframework.core.io.Resource;
import org.springframework.core.io.support.PathMatchingResourcePatternResolver;

import java.io.IOException;
import java.io.Reader;
import java.io.StringReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;

/**
 * 基于模块子目录的 Flyway 资源加载器。
 *
 * <p>单库单 {@code public} schema 模式下，按模块各自路径 {@code classpath*:db/migration/{module}/*.sql}
 * 加载 SQL 迁移脚本；当 {@code normalizeSharedTables=true} 时，自动将多服务可能重复声明的共享表
 * （{@code eagle_audit_log}、{@code event_publication}、{@code outbox_record}、
 * {@code outbox_instance}、{@code outbox_partition}）及其索引规范化为 {@code IF NOT EXISTS}，
 * 在不改写原服务 SQL 文件与历史校验和的前提下实现同库幂等迁移。
 */
public class IdempotentSharedTableResourceProvider implements ResourceProvider {

    private static final Pattern CREATE_AUDIT_TABLE = Pattern.compile(
            "(?i)\\bcreate\\s+table\\s+(?!if\\s+not\\s+exists\\b)"
                    + "(eagle_audit_log|event_publication|outbox_record|outbox_instance|outbox_partition)\\b");
    private static final Pattern CREATE_AUDIT_INDEX = Pattern.compile(
            "(?i)\\bcreate\\s+index\\s+(?!if\\s+not\\s+exists\\b)"
                    + "(idx_audit_log_occurred_at|idx_audit_log_operator|idx_audit_log_module|idx_audit_log_tenant"
                    + "|event_publication_serialized_event_hash_idx|event_publication_by_completion_date_idx"
                    + "|idx_outbox_[a-z0-9_]+)\\b");

    private final List<LoadableResource> resources;
    private final Map<String, LoadableResource> byName;

    /**
     * 构造指定模块的 Flyway 资源提供者。
     *
     * @param module                模块目录名（如 {@code auth}、{@code system}）
     * @param normalizeSharedTables 是否对公共审计表及索引做幂等 {@code IF NOT EXISTS} 改写
     */
    public IdempotentSharedTableResourceProvider(String module, boolean normalizeSharedTables) {
        this(module, normalizeSharedTables, IdempotentSharedTableResourceProvider.class.getClassLoader());
    }

    IdempotentSharedTableResourceProvider(String module, boolean normalizeSharedTables, ClassLoader classLoader) {
        String pattern = "classpath*:db/migration/" + module + "/*.sql";
        PathMatchingResourcePatternResolver resolver = new PathMatchingResourcePatternResolver(classLoader);
        Resource[] found;
        try {
            found = resolver.getResources(pattern);
        } catch (IOException e) {
            throw new IllegalStateException("Failed to scan Flyway migrations for module: " + module, e);
        }

        List<LoadableResource> loaded = new ArrayList<>(found.length);
        Map<String, LoadableResource> index = new LinkedHashMap<>();
        for (Resource springResource : found) {
            String filename = springResource.getFilename();
            if (filename == null || filename.isBlank()) {
                continue;
            }
            String relativePath = "db/migration/" + module + "/" + filename;
            LoadableResource loadable = new ModuleSqlLoadableResource(
                    springResource, filename, relativePath, normalizeSharedTables);
            loaded.add(loadable);
            index.put(relativePath, loadable);
            index.putIfAbsent(filename, loadable);
        }
        loaded.sort(Comparator.comparing(LoadableResource::getFilename));
        this.resources = List.copyOf(loaded);
        this.byName = Map.copyOf(index);
    }

    @Override
    public @Nullable LoadableResource getResource(String name) {
        return byName.get(name);
    }

    @Override
    public Collection<LoadableResource> getResources(String prefix, String[] suffixes) {
        List<LoadableResource> matched = new ArrayList<>();
        for (LoadableResource resource : resources) {
            String filename = resource.getFilename();
            if (!filename.startsWith(prefix)) {
                continue;
            }
            for (String suffix : suffixes) {
                if (filename.endsWith(suffix)) {
                    matched.add(resource);
                    break;
                }
            }
        }
        return matched;
    }

    static String normalizeSharedDdl(String sql) {
        String normalized = CREATE_AUDIT_TABLE.matcher(sql)
                .replaceAll("create table if not exists $1");
        return CREATE_AUDIT_INDEX.matcher(normalized)
                .replaceAll("create index if not exists $1");
    }

    private static final class ModuleSqlLoadableResource extends LoadableResource {

        private final Resource delegate;
        private final String filename;
        private final String relativePath;
        private final boolean normalizeSharedTables;

        private ModuleSqlLoadableResource(Resource delegate,
                                          String filename,
                                          String relativePath,
                                          boolean normalizeSharedTables) {
            this.delegate = delegate;
            this.filename = filename;
            this.relativePath = relativePath;
            this.normalizeSharedTables = normalizeSharedTables;
        }

        @Override
        public Reader read() {
            try {
                String content = new String(delegate.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
                if (normalizeSharedTables) {
                    content = normalizeSharedDdl(content);
                }
                return new StringReader(content);
            } catch (IOException e) {
                throw new IllegalStateException("Failed to read Flyway migration: " + relativePath, e);
            }
        }

        @Override
        public String getAbsolutePath() {
            return relativePath;
        }

        @Override
        public String getAbsolutePathOnDisk() {
            return "";
        }

        @Override
        public String getFilename() {
            return filename;
        }

        @Override
        public String getRelativePath() {
            return relativePath;
        }
    }
}

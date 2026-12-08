package com.eagle.xxljob.support;

import com.eagle.xxljob.properties.XxlJobProperties;
import com.xxl.job.core.handler.annotation.XxlJob;
import lombok.extern.slf4j.Slf4j;
import org.jspecify.annotations.Nullable;
import org.springframework.aop.support.AopUtils;
import org.springframework.context.ApplicationContext;
import org.springframework.context.SmartLifecycle;
import org.springframework.core.MethodIntrospector;
import org.springframework.core.annotation.AnnotatedElementUtils;
import org.springframework.scheduling.concurrent.ThreadPoolTaskScheduler;
import org.springframework.scheduling.support.CronTrigger;
import org.springframework.util.ReflectionUtils;

import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ScheduledFuture;

/**
 * 单体本地模式 {@code @XxlJob} 进程内调度器（{@code eagle.xxl-job.mode=local}）。
 *
 * <p>在不连接 XXL-Job Admin 且不开启 Netty 执行器端口的前提下，扫描容器中所有标注
 * {@link XxlJob} 的处理器方法，在启动时触发 {@code init} 回调、按 {@code eagle.xxl-job.local-crons}
 * 使用 {@link ThreadPoolTaskScheduler} 执行定时任务，并支持手工触发与停机时调用 {@code destroy} 回调。
 */
@Slf4j
public class LocalXxlJobScheduler implements SmartLifecycle {

    private final ApplicationContext applicationContext;
    private final XxlJobProperties properties;
    private final Map<String, RegisteredJob> jobs = new LinkedHashMap<>();
    private final Set<String> scheduledJobNames = new LinkedHashSet<>();
    private final List<ScheduledFuture<?>> futures = new ArrayList<>();
    private @Nullable ThreadPoolTaskScheduler scheduler;
    private volatile boolean running;

    public LocalXxlJobScheduler(ApplicationContext applicationContext, XxlJobProperties properties) {
        this.applicationContext = applicationContext;
        this.properties = properties;
    }

    @Override
    public synchronized void start() {
        if (running) {
            return;
        }
        discoverJobs();
        for (RegisteredJob job : jobs.values()) {
            invokeLifecycle(job.bean(), job.initMethod(), job.name(), "init");
        }

        ThreadPoolTaskScheduler taskScheduler = new ThreadPoolTaskScheduler();
        taskScheduler.setPoolSize(Math.max(1, properties.getLocalPoolSize()));
        taskScheduler.setThreadNamePrefix("eagle-local-job-");
        taskScheduler.setDaemon(true);
        taskScheduler.initialize();
        this.scheduler = taskScheduler;

        properties.getLocalCrons().forEach((jobName, cron) -> {
            if (cron == null || cron.isBlank()) {
                return;
            }
            RegisteredJob job = jobs.get(jobName);
            if (job == null) {
                log.warn("local-crons configured unknown @XxlJob [{}], ignored", jobName);
                return;
            }
            ScheduledFuture<?> future = taskScheduler.schedule(
                    () -> invokeSafely(job),
                    new CronTrigger(cron.trim()));
            if (future != null) {
                futures.add(future);
                scheduledJobNames.add(jobName);
                log.info("Scheduled local @XxlJob [{}] with cron [{}]", jobName, cron.trim());
            }
        });

        for (String jobName : jobs.keySet()) {
            if (!scheduledJobNames.contains(jobName)) {
                log.info("Registered local @XxlJob [{}] without cron (manual trigger only)", jobName);
            }
        }
        running = true;
    }

    @Override
    public synchronized void stop() {
        if (!running) {
            return;
        }
        for (ScheduledFuture<?> future : futures) {
            future.cancel(false);
        }
        futures.clear();
        if (scheduler != null) {
            scheduler.shutdown();
            scheduler = null;
        }
        for (RegisteredJob job : jobs.values()) {
            invokeLifecycle(job.bean(), job.destroyMethod(), job.name(), "destroy");
        }
        jobs.clear();
        scheduledJobNames.clear();
        running = false;
    }

    @Override
    public boolean isRunning() {
        return running;
    }

    /**
     * 获取当前扫描到的全部 {@code @XxlJob} 名称集合。
     *
     * @return 任务名只读集合
     */
    public Set<String> registeredJobNames() {
        return Collections.unmodifiableSet(new LinkedHashSet<>(jobs.keySet()));
    }

    /**
     * 获取已绑定定时调度的 {@code @XxlJob} 名称集合。
     *
     * @return 已调度任务名只读集合
     */
    public Set<String> scheduledJobNames() {
        return Collections.unmodifiableSet(new LinkedHashSet<>(scheduledJobNames));
    }

    /**
     * 立即同步触发指定名称的 {@code @XxlJob} 任务（供管理接口或测试触发）。
     *
     * @param jobName {@link XxlJob#value()} 任务名
     */
    public void trigger(String jobName) {
        RegisteredJob job = jobs.get(jobName);
        if (job == null) {
            throw new IllegalArgumentException("Unknown local @XxlJob: " + jobName);
        }
        invokeSafely(job);
    }

    private void discoverJobs() {
        jobs.clear();
        String[] beanNames = applicationContext.getBeanNamesForType(Object.class, false, false);
        for (String beanName : beanNames) {
            Class<?> beanType = applicationContext.getType(beanName, false);
            if (beanType == null) {
                continue;
            }
            Map<Method, XxlJob> annotated = selectXxlJobMethods(beanType);
            if (annotated.isEmpty()) {
                continue;
            }
            Object bean = applicationContext.getBean(beanName);
            Class<?> targetClass = AopUtils.getTargetClass(bean);
            Map<Method, XxlJob> targetMethods = targetClass == beanType
                    ? annotated
                    : selectXxlJobMethods(targetClass);
            for (Map.Entry<Method, XxlJob> entry : targetMethods.entrySet()) {
                Method method = entry.getKey();
                XxlJob xxlJob = entry.getValue();
                String jobName = xxlJob.value();
                if (jobName == null || jobName.isBlank()) {
                    continue;
                }
                if (method.getParameterCount() != 0) {
                    throw new IllegalStateException(
                            "Local @XxlJob method must take zero parameters: " + targetClass.getName() + "#" + method.getName());
                }
                if (jobs.containsKey(jobName)) {
                    throw new IllegalStateException("Duplicate @XxlJob handler name: " + jobName);
                }
                Method invocable = AopUtils.selectInvocableMethod(method, bean.getClass());
                ReflectionUtils.makeAccessible(invocable);
                Method initMethod = findLifecycleMethod(targetClass, xxlJob.init());
                Method destroyMethod = findLifecycleMethod(targetClass, xxlJob.destroy());
                jobs.put(jobName, new RegisteredJob(jobName, bean, invocable, initMethod, destroyMethod));
            }
        }
    }

    private static Map<Method, XxlJob> selectXxlJobMethods(Class<?> type) {
        try {
            return MethodIntrospector.selectMethods(type,
                    (MethodIntrospector.MetadataLookup<XxlJob>) method ->
                            AnnotatedElementUtils.findMergedAnnotation(method, XxlJob.class));
        } catch (Throwable ex) {
            return Map.of();
        }
    }

    private static @Nullable Method findLifecycleMethod(Class<?> targetClass, @Nullable String methodName) {
        if (methodName == null || methodName.isBlank()) {
            return null;
        }
        Method method = ReflectionUtils.findMethod(targetClass, methodName.trim());
        if (method == null) {
            throw new IllegalStateException(
                    "Configured @XxlJob lifecycle method [" + methodName + "] not found on " + targetClass.getName());
        }
        ReflectionUtils.makeAccessible(method);
        return method;
    }

    private static void invokeLifecycle(Object bean, @Nullable Method method, String jobName, String phase) {
        if (method == null) {
            return;
        }
        try {
            method.invoke(bean);
        } catch (IllegalAccessException | InvocationTargetException ex) {
            throw new IllegalStateException(
                    "Failed to invoke @XxlJob " + phase + " method for [" + jobName + "]", ex);
        }
    }

    private static void invokeSafely(RegisteredJob job) {
        try {
            job.method().invoke(job.bean());
        } catch (IllegalAccessException | InvocationTargetException ex) {
            Throwable cause = ex instanceof InvocationTargetException ite && ite.getCause() != null
                    ? ite.getCause() : ex;
            log.error("Local @XxlJob [{}] execution failed", job.name(), cause);
        } catch (RuntimeException ex) {
            log.error("Local @XxlJob [{}] execution failed", job.name(), ex);
        }
    }

    private record RegisteredJob(
            String name,
            Object bean,
            Method method,
            @Nullable Method initMethod,
            @Nullable Method destroyMethod) {
    }
}

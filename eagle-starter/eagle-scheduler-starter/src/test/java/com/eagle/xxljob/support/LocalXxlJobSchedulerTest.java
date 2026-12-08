package com.eagle.xxljob.support;

import com.eagle.xxljob.properties.XxlJobProperties;
import com.xxl.job.core.handler.annotation.XxlJob;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.context.annotation.AnnotationConfigApplicationContext;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@DisplayName("LocalXxlJobScheduler 本地调度器")
class LocalXxlJobSchedulerTest {

    @Test
    @DisplayName("扫描 @XxlJob、执行 init/destroy 生命周期、按 localCrons 调度并容错单次异常")
    void shouldScheduleCronJobsInvokeLifecycleAndIsolateFailures() throws Exception {
        AnnotationConfigApplicationContext context = new AnnotationConfigApplicationContext(JobsConfig.class);
        CountDownLatch cronLatch = new CountDownLatch(1);
        JobsConfig.ScheduledJobs jobBean = context.getBean(JobsConfig.ScheduledJobs.class);
        jobBean.setLatch(cronLatch);

        XxlJobProperties props = new XxlJobProperties();
        props.setMode(XxlJobProperties.Mode.LOCAL);
        props.setLocalPoolSize(2);
        props.setLocalCrons(Map.of(
                "cronJob", "* * * * * *",
                "blankCronJob", "   ",
                "unknownJob", "* * * * * *"));

        LocalXxlJobScheduler scheduler = new LocalXxlJobScheduler(context, props);
        try {
            // 幂等启停保护
            scheduler.start();
            assertThat(scheduler.isRunning()).isTrue();
            assertThat(jobBean.initCalled.get()).isTrue();
            assertThat(scheduler.registeredJobNames())
                    .containsExactlyInAnyOrder("cronJob", "failingJob", "manualJob");
            assertThat(scheduler.scheduledJobNames()).containsExactly("cronJob");

            assertThat(cronLatch.await(3, TimeUnit.SECONDS)).isTrue();
            assertThat(jobBean.cronCount.get()).isGreaterThanOrEqualTo(1);

            scheduler.trigger("manualJob");
            assertThat(jobBean.manualCount.get()).isEqualTo(1);

            // 任务异常应被安全记录而不向上抛出影响后续调度
            scheduler.trigger("failingJob");
            assertThat(jobBean.failingCount.get()).isEqualTo(1);

            assertThatThrownBy(() -> scheduler.trigger("missingJob"))
                    .isInstanceOf(IllegalArgumentException.class);
        } finally {
            scheduler.stop();
            scheduler.stop();
            assertThat(scheduler.isRunning()).isFalse();
            assertThat(jobBean.destroyCalled.get()).isTrue();
            context.close();
        }
    }

    @Test
    @DisplayName("跨模块聚合存在重复 @XxlJob 名称时应 fail-fast")
    void shouldFailFastOnDuplicateJobNames() {
        try (AnnotationConfigApplicationContext context = new AnnotationConfigApplicationContext(DuplicateJobsConfig.class)) {
            XxlJobProperties props = new XxlJobProperties();
            props.setMode(XxlJobProperties.Mode.LOCAL);
            LocalXxlJobScheduler scheduler = new LocalXxlJobScheduler(context, props);

            assertThatThrownBy(scheduler::start)
                    .isInstanceOf(IllegalStateException.class)
                    .hasMessageContaining("Duplicate @XxlJob");
        }
    }

    @Test
    @DisplayName("本地模式拒绝带参数方法、缺失生命周期方法，并容错生命周期异常与忽略空白任务名")
    void shouldValidateJobSignatureAndLifecycleCallbacks() {
        try (AnnotationConfigApplicationContext context = new AnnotationConfigApplicationContext(ParameterizedJobConfig.class)) {
            LocalXxlJobScheduler scheduler = new LocalXxlJobScheduler(context, new XxlJobProperties());
            assertThatThrownBy(scheduler::start)
                    .isInstanceOf(IllegalStateException.class)
                    .hasMessageContaining("zero parameters");
        }

        try (AnnotationConfigApplicationContext context = new AnnotationConfigApplicationContext(MissingLifecycleConfig.class)) {
            LocalXxlJobScheduler scheduler = new LocalXxlJobScheduler(context, new XxlJobProperties());
            assertThatThrownBy(scheduler::start)
                    .isInstanceOf(IllegalStateException.class)
                    .hasMessageContaining("lifecycle method");
        }

        try (AnnotationConfigApplicationContext context = new AnnotationConfigApplicationContext(ThrowingInitConfig.class)) {
            LocalXxlJobScheduler scheduler = new LocalXxlJobScheduler(context, new XxlJobProperties());
            assertThatThrownBy(scheduler::start)
                    .isInstanceOf(IllegalStateException.class)
                    .hasMessageContaining("Failed to invoke @XxlJob init");
        }

        try (AnnotationConfigApplicationContext context = new AnnotationConfigApplicationContext(BlankJobNameConfig.class)) {
            LocalXxlJobScheduler scheduler = new LocalXxlJobScheduler(context, new XxlJobProperties());
            scheduler.start();
            assertThat(scheduler.registeredJobNames()).isEmpty();
            scheduler.stop();
        }
    }

    @Configuration
    static class JobsConfig {

        @Bean
        ScheduledJobs scheduledJobs() {
            return new ScheduledJobs();
        }

        static class ScheduledJobs {
            final AtomicBoolean initCalled = new AtomicBoolean(false);
            final AtomicBoolean destroyCalled = new AtomicBoolean(false);
            final AtomicInteger cronCount = new AtomicInteger(0);
            final AtomicInteger manualCount = new AtomicInteger(0);
            final AtomicInteger failingCount = new AtomicInteger(0);
            private volatile CountDownLatch latch = new CountDownLatch(0);

            void setLatch(CountDownLatch latch) {
                this.latch = latch;
            }

            public void onInit() {
                initCalled.set(true);
            }

            public void onDestroy() {
                destroyCalled.set(true);
            }

            @XxlJob(value = "cronJob", init = "onInit", destroy = "onDestroy")
            public void cronJob() {
                cronCount.incrementAndGet();
                latch.countDown();
            }

            @XxlJob("manualJob")
            public void manualJob() {
                manualCount.incrementAndGet();
            }

            @XxlJob("failingJob")
            public void failingJob() {
                failingCount.incrementAndGet();
                throw new IllegalStateException("simulated job failure");
            }
        }
    }

    @Configuration
    static class DuplicateJobsConfig {
        @Bean
        JobA jobA() {
            return new JobA();
        }

        @Bean
        JobB jobB() {
            return new JobB();
        }

        static class JobA {
            @XxlJob("sameName")
            public void run() {
            }
        }

        static class JobB {
            @XxlJob("sameName")
            public void run() {
            }
        }
    }

    @Configuration
    static class ParameterizedJobConfig {
        @Bean
        ParamJob paramJob() {
            return new ParamJob();
        }

        static class ParamJob {
            @XxlJob("paramJob")
            public void run(String arg) {
            }
        }
    }

    @Configuration
    static class MissingLifecycleConfig {
        @Bean
        MissingInitJob missingInitJob() {
            return new MissingInitJob();
        }

        static class MissingInitJob {
            @XxlJob(value = "missingInitJob", init = "notExists")
            public void run() {
            }
        }
    }

    @Configuration
    static class ThrowingInitConfig {
        @Bean
        BadInitJob badInitJob() {
            return new BadInitJob();
        }

        static class BadInitJob {
            public void failInit() {
                throw new IllegalStateException("init boom");
            }

            @XxlJob(value = "badInitJob", init = "failInit")
            public void run() {
            }
        }
    }

    @Configuration
    static class BlankJobNameConfig {
        @Bean
        BlankJob blankJob() {
            return new BlankJob();
        }

        static class BlankJob {
            @XxlJob("   ")
            public void run() {
            }
        }
    }
}

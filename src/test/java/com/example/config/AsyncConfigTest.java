package com.example.config;

import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.autoconfigure.task.TaskExecutionAutoConfiguration;
import org.springframework.boot.autoconfigure.task.TaskSchedulingAutoConfiguration;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.scheduling.annotation.Async;
import org.springframework.scheduling.annotation.EnableAsync;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.scheduling.concurrent.ThreadPoolTaskExecutor;

import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;

class AsyncConfigTest {

    @EnableAsync
    @EnableScheduling
    static class AsyncApplication {
    }

    static class Worker {
        @Async
        public CompletableFuture<String> threadName() {
            return CompletableFuture.completedFuture(Thread.currentThread().getName());
        }
    }

    // Without a pool every @Async call would start a thread of its own, with no limit.
    @Test
    void asyncMethod_withSchedulerInTheContext_runsOnThePooledExecutor() {
        new ApplicationContextRunner()
                .withConfiguration(AutoConfigurations.of(TaskExecutionAutoConfiguration.class, TaskSchedulingAutoConfiguration.class))
                .withUserConfiguration(AsyncApplication.class, AsyncConfig.class, Worker.class)
                .run(context -> {
                    String thread = context.getBean(Worker.class).threadName().get(5, TimeUnit.SECONDS);

                    assertThat(thread).startsWith(context.getBean("applicationTaskExecutor", ThreadPoolTaskExecutor.class)
                            .getThreadNamePrefix());
                });
    }
}

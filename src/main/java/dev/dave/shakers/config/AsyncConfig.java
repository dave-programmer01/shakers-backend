package dev.dave.shakers.config;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.task.SimpleAsyncTaskExecutor;
import org.springframework.scheduling.annotation.EnableAsync;

@Configuration
@EnableAsync
public class AsyncConfig {

    /**
     * For work that runs after a commit: WebSocket snapshots (LineBroadcaster) and pushes (PushNotifications).
     * Off the request thread for two reasons. No HTTP request waits on Expo. And the request thread must not
     * hold its own DB connection while asking for another one: done in the committing thread, a burst of
     * changes as big as the connection pool had every thread holding one connection and waiting for a second
     * (caught by LineServiceTest's 10-way concurrent join). Here each task needs one connection at most.
     * Virtual threads, since the tasks mostly wait on the network. On shutdown, running tasks get 5 seconds.
     */
    @Bean
    SimpleAsyncTaskExecutor afterCommitExecutor() {
        SimpleAsyncTaskExecutor executor = new SimpleAsyncTaskExecutor("after-commit-");
        executor.setVirtualThreads(true);
        executor.setTaskTerminationTimeout(5_000);
        return executor;
    }
}

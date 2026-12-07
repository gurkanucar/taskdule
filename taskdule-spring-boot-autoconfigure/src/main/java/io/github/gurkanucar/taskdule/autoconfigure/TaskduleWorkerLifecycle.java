package io.github.gurkanucar.taskdule.autoconfigure;

import io.github.gurkanucar.taskdule.core.worker.JobWorker;
import java.util.function.Supplier;
import org.springframework.context.SmartLifecycle;

/**
 * Runs the worker with the application context. Starts after all beans (and job handlers) are
 * ready; stops after the web server has stopped accepting requests.
 */
public final class TaskduleWorkerLifecycle implements SmartLifecycle {

    /** Lower than the web server's graceful shutdown phase, so it stops later. */
    public static final int PHASE = SmartLifecycle.DEFAULT_PHASE - 2048;

    private final Supplier<JobWorker> serverFactory;
    private volatile JobWorker server;

    public TaskduleWorkerLifecycle(Supplier<JobWorker> serverFactory) {
        this.serverFactory = serverFactory;
    }

    @Override
    public void start() {
        JobWorker server = serverFactory.get();
        server.start();
        this.server = server;
    }

    @Override
    public void stop() {
        JobWorker server = this.server;
        if (server != null) {
            server.stop();
            this.server = null;
        }
    }

    @Override
    public boolean isRunning() {
        JobWorker server = this.server;
        return server != null && server.isRunning();
    }

    @Override
    public int getPhase() {
        return PHASE;
    }
}

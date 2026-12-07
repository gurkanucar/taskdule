package io.github.gurkanucar.taskdule.core.job;

/** Code run by a job defined in code, such as a recurring job registered with a lambda. */
@FunctionalInterface
public interface JobAction {

    void run(JobContext context) throws Exception;
}

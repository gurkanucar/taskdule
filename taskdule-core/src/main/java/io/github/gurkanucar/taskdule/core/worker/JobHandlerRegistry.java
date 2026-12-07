package io.github.gurkanucar.taskdule.core.worker;

import io.github.gurkanucar.taskdule.core.job.Job;
import io.github.gurkanucar.taskdule.core.job.JobHandler;
import io.github.gurkanucar.taskdule.core.job.JobOptions;
import io.github.gurkanucar.taskdule.core.job.JobTypes;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;

/**
 * The job types this application knows, by name. Only registered handlers ever run: a job type
 * stored in the database never maps to arbitrary code.
 */
public final class JobHandlerRegistry {

    private final Map<String, RegisteredHandler> handlers = new ConcurrentHashMap<>();
    private volatile boolean sealed;

    /**
     * Ends startup: from now on new job types are rejected. A handler added later would exist only
     * on this instance and only until it restarts, so other instances (and this one after a
     * restart) would find no handler for its jobs. Called when the worker starts and, in Spring,
     * when the application context is ready. Registering an already registered handler again is
     * still allowed.
     */
    public void seal() {
        sealed = true;
    }

    public boolean isSealed() {
        return sealed;
    }

    /** Registers a handler, reading its job type and payload type from its class. */
    public RegisteredHandler register(JobHandler<?, ?> handler) {
        return register(handler.getClass(), handler);
    }

    /**
     * Registers a handler using {@code handlerClass} for the job type, generic types and
     * {@link Job}; use this when {@code handler} is a proxy.
     */
    public RegisteredHandler register(Class<?> handlerClass, JobHandler<?, ?> handler) {
        Class<?>[] types = JobTypes.resolveTypeArguments(handlerClass);
        return add(new RegisteredHandler(JobTypes.nameOf(handlerClass), types[0], types[1],
                handler, JobOptions.of(JobTypes.definitionOf(handlerClass))));
    }

    /** Registers a handler with explicit types, for lambdas and other generic-less handlers. */
    public RegisteredHandler register(String jobType, Class<?> payloadType, Class<?> resultType,
            JobHandler<?, ?> handler) {
        return register(jobType, payloadType, resultType, handler, JobOptions.NONE);
    }

    /** Like {@link #register(String, Class, Class, JobHandler)} with queue, timeout etc. */
    public RegisteredHandler register(String jobType, Class<?> payloadType, Class<?> resultType,
            JobHandler<?, ?> handler, JobOptions options) {
        return add(new RegisteredHandler(jobType, payloadType, resultType, handler, options));
    }

    /**
     * Registers a {@link Job} method.
     *
     * @param target the object to invoke the method on (may be a proxy)
     * @param method the method to invoke, callable on {@code target}
     * @param definition the annotation, possibly found on another declaration of the method
     * @param declaringClass the user class, for the default job type name
     */
    public RegisteredHandler registerMethod(Object target, Method method,
            Job definition, Class<?> declaringClass) {
        String jobType = definition.name().isBlank()
                ? JobTypes.userClass(declaringClass).getName() + "#" + method.getName()
                : definition.name(); // same rule as JobTypes.nameOf(Method, Class)
        return registerMethod(target, method, jobType, JobOptions.of(definition));
    }

    /** Registers a method as job type {@code jobType} with the given defaults. */
    public RegisteredHandler registerMethod(Object target, Method method, String jobType,
            JobOptions options) {
        MethodJobHandler handler = new MethodJobHandler(target, method);
        return add(new RegisteredHandler(jobType, handler.payloadType(), handler.resultType(),
                handler, options));
    }

    /** Registers every {@link Job} method of {@code bean} and its superclasses. */
    public List<RegisteredHandler> registerAnnotatedMethods(Object bean) {
        Class<?> userClass = JobTypes.userClass(bean.getClass());
        List<RegisteredHandler> registered = new ArrayList<>();
        for (Class<?> type = userClass; type != null && type != Object.class;
                type = type.getSuperclass()) {
            for (Method method : type.getDeclaredMethods()) {
                Job definition = method.getAnnotation(Job.class);
                if (definition != null && !method.isBridge()
                        && !Modifier.isStatic(method.getModifiers())) {
                    registered.add(registerMethod(bean, method, definition, userClass));
                }
            }
        }
        return registered;
    }

    public Optional<RegisteredHandler> find(String jobType) {
        return Optional.ofNullable(handlers.get(jobType));
    }

    public Collection<RegisteredHandler> all() {
        return List.copyOf(handlers.values());
    }

    private RegisteredHandler add(RegisteredHandler registered) {
        RegisteredHandler existing = handlers.get(registered.jobType());
        if (existing != null && existing.handler().equals(registered.handler())) {
            return existing;
        }
        if (sealed) {
            throw new IllegalStateException("Cannot add job type '" + registered.jobType()
                    + "' after startup: code registered now would exist only on this instance "
                    + "and be lost on restart. Define jobs at startup (a constructor or "
                    + "@PostConstruct). To schedule an existing job type at runtime, use "
                    + "RecurringJobs.register(RecurringJobDefinition.builder(name, jobType)...).");
        }
        RegisteredHandler previous = handlers.putIfAbsent(registered.jobType(), registered);
        if (previous != null && !previous.handler().equals(registered.handler())) {
            throw new IllegalStateException("Job type '" + registered.jobType()
                    + "' is registered twice: " + describe(previous.handler()) + " and "
                    + describe(registered.handler()));
        }
        return previous != null ? previous : registered;
    }

    private static String describe(JobHandler<?, ?> handler) {
        return handler instanceof MethodJobHandler method ? method.toString()
                : handler.getClass().getName();
    }
}

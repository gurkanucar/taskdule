package io.github.gurkanucar.taskdule.core.worker;

import io.github.gurkanucar.taskdule.core.job.JobArguments;
import io.github.gurkanucar.taskdule.core.job.JobContext;
import io.github.gurkanucar.taskdule.core.job.JobHandler;
import io.github.gurkanucar.taskdule.core.retry.NonRetryableJobException;
import java.lang.invoke.MethodType;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.lang.reflect.Type;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Objects;
import org.jspecify.annotations.Nullable;

/**
 * Runs a {@link io.github.gurkanucar.taskdule.core.job.Job} method. The method takes any number
 * of payload parameters and optionally a {@link JobContext}, in any order. With several payload
 * parameters the payload is a {@link JobArguments}.
 */
final class MethodJobHandler implements JobHandler<Object, Object> {

    private final Object target;
    private final Method method;
    private final int[] payloadIndexes;
    private final int contextIndex;
    private final Class<?> payloadType;
    private final Type @Nullable [] argumentTypes;

    MethodJobHandler(Object target, Method method) {
        this.target = Objects.requireNonNull(target, "target");
        this.method = Objects.requireNonNull(method, "method");
        Class<?>[] parameters = method.getParameterTypes();
        int context = -1;
        List<Integer> payload = new ArrayList<>();
        for (int i = 0; i < parameters.length; i++) {
            if (parameters[i] == JobContext.class) {
                if (context >= 0) {
                    throw new IllegalArgumentException("Job method " + method
                            + " has more than one JobContext parameter");
                }
                context = i;
            } else {
                payload.add(i);
            }
        }
        this.payloadIndexes = payload.stream().mapToInt(Integer::intValue).toArray();
        this.contextIndex = context;
        if (payloadIndexes.length > 1) {
            // Several parameters: the payload is a JobArguments, one value per parameter.
            this.payloadType = JobArguments.class;
            Type[] generic = method.getGenericParameterTypes();
            this.argumentTypes = Arrays.stream(payloadIndexes).mapToObj(i -> generic[i])
                    .toArray(Type[]::new);
        } else {
            this.payloadType = payloadIndexes.length == 1
                    ? MethodType.methodType(parameters[payloadIndexes[0]]).wrap().returnType()
                    : Void.class;
            this.argumentTypes = null;
        }
        method.trySetAccessible();
    }

    Class<?> payloadType() {
        return payloadType;
    }

    /** Declared types of the payload parameters if there are several, otherwise null. */
    Type @Nullable [] argumentTypes() {
        return argumentTypes;
    }

    Class<?> resultType() {
        return MethodType.methodType(method.getReturnType()).wrap().returnType();
    }

    @Override
    public @Nullable Object execute(@Nullable Object payload, JobContext context)
            throws Exception {
        Object[] arguments = new Object[method.getParameterCount()];
        if (argumentTypes != null) {
            if (payload != null) {
                List<@Nullable Object> values = ((JobArguments) payload).values();
                if (values.size() != payloadIndexes.length) {
                    throw new NonRetryableJobException("Job method " + this + " takes "
                            + payloadIndexes.length + " arguments but the job has "
                            + values.size());
                }
                for (int i = 0; i < payloadIndexes.length; i++) {
                    arguments[payloadIndexes[i]] = values.get(i);
                }
            }
        } else if (payloadIndexes.length == 1) {
            arguments[payloadIndexes[0]] = payload;
        }
        if (contextIndex >= 0) {
            arguments[contextIndex] = context;
        }
        try {
            return method.invoke(target, arguments);
        } catch (InvocationTargetException e) {
            Throwable cause = e.getCause();
            if (cause instanceof Exception exception) {
                throw exception;
            }
            if (cause instanceof Error error) {
                throw error;
            }
            throw e;
        }
    }

    // Same bean and method: registering it twice (for example via two annotations) is fine.
    @Override
    public boolean equals(Object other) {
        return other instanceof MethodJobHandler that && that.target == target
                && that.method.equals(method);
    }

    @Override
    public int hashCode() {
        return System.identityHashCode(target) * 31 + method.hashCode();
    }

    @Override
    public String toString() {
        return method.getDeclaringClass().getName() + "#" + method.getName();
    }
}

package io.github.gurkanucar.taskdule.core.job;

import io.github.gurkanucar.taskdule.core.recurring.RecurringJob;
import java.lang.reflect.Method;
import java.lang.reflect.ParameterizedType;
import java.lang.reflect.Type;
import org.jspecify.annotations.Nullable;

/**
 * Resolves job type names and payload/result types from handler classes.
 */
public final class JobTypes {

    private JobTypes() {
    }

    /** Returns the class the user wrote, skipping generated subclasses such as CGLIB proxies. */
    public static Class<?> userClass(Class<?> type) {
        Class<?> current = type;
        while (current.getName().contains("$$")
                && current.getSuperclass() != null
                && current.getSuperclass() != Object.class) {
            current = current.getSuperclass();
        }
        return current;
    }

    public static @Nullable Job definitionOf(Class<?> handlerType) {
        return userClass(handlerType).getAnnotation(Job.class);
    }

    /** The stored job type name: {@link Job#name()} or the fully qualified class name. */
    public static String nameOf(Class<?> handlerType) {
        Class<?> type = userClass(handlerType);
        Job definition = type.getAnnotation(Job.class);
        if (definition != null && !definition.name().isBlank()) {
            return definition.name();
        }
        return type.getName();
    }

    /**
     * The stored job type name of a job method on a bean of {@code beanClass}: {@link Job#name()};
     * for {@code @Job} without a name {@code BeanClass#method}; for a {@link RecurringJob} method
     * its name.
     *
     * @throws IllegalArgumentException if the method is not a job
     */
    /** Message for a method with both {@link Job} and {@link RecurringJob}. */
    public static String bothAnnotations(Method method) {
        return "Recurring method " + method + " has @Job as well: put queue, timeout, "
                + "maxAttempts and priority on @RecurringJob and remove @Job";
    }

    public static String nameOf(Method method, Class<?> beanClass) {
        Job job = method.getAnnotation(Job.class);
        RecurringJob recurring = method.getAnnotation(RecurringJob.class);
        if (job != null && recurring != null) {
            throw new IllegalArgumentException(bothAnnotations(method));
        }
        if (job != null && !job.name().isBlank()) {
            return job.name();
        }
        if (job != null) {
            return userClass(beanClass).getName() + "#" + method.getName();
        }
        if (recurring != null) {
            return recurring.name();
        }
        throw new IllegalArgumentException(method + " is not a job: annotate it with @Job");
    }

    /**
     * Returns {@code [payloadType, resultType]} declared by the handler class, using
     * {@code Object.class} for anything that cannot be resolved (for example lambdas).
     */
    public static Class<?>[] resolveTypeArguments(Class<?> handlerType) {
        for (Class<?> type = userClass(handlerType); type != null && type != Object.class;
                type = type.getSuperclass()) {
            Type[] arguments = findJobHandlerArguments(type);
            if (arguments != null) {
                return new Class<?>[] {toClass(arguments[0]), toClass(arguments[1])};
            }
        }
        return new Class<?>[] {Object.class, Object.class};
    }

    private static Type @Nullable [] findJobHandlerArguments(Class<?> type) {
        for (Type candidate : type.getGenericInterfaces()) {
            if (candidate instanceof ParameterizedType parameterized
                    && parameterized.getRawType() == JobHandler.class) {
                return parameterized.getActualTypeArguments();
            }
            Class<?> raw = toClass(candidate);
            if (raw != JobHandler.class && JobHandler.class.isAssignableFrom(raw)) {
                Type[] nested = findJobHandlerArguments(raw);
                if (nested != null) {
                    return nested;
                }
            }
        }
        return null;
    }

    private static Class<?> toClass(Type type) {
        if (type instanceof Class<?> c) {
            return c;
        }
        if (type instanceof ParameterizedType parameterized
                && parameterized.getRawType() instanceof Class<?> raw) {
            return raw;
        }
        return Object.class;
    }
}

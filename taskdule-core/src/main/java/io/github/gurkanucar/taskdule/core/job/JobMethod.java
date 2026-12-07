package io.github.gurkanucar.taskdule.core.job;

import java.io.Serializable;
import java.lang.invoke.MethodHandleInfo;
import java.lang.invoke.MethodType;
import java.lang.invoke.SerializedLambda;
import java.lang.reflect.Method;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import org.jspecify.annotations.Nullable;

/**
 * Method references to {@link Job} methods, such as {@code EmailJobs::sendWelcome}, so jobs can
 * be created without spelling out their name:
 *
 * <pre>{@code
 * jobs.enqueue(EmailJobs::sendWelcome, new Welcome("ada@example.com"));
 * jobs.enqueue(EmailJobs::send, "ada@example.com", "Ada");      // several arguments
 * jobs.schedule(ReportJobs::rebuild, Instant.now().plus(5, ChronoUnit.DAYS));
 * }</pre>
 *
 * <p>The reference only identifies the method; it is never called on the caller's side and no
 * bytecode is analysed. What is stored is the job type name ({@link Job#name()}), and a worker
 * runs the method of its own bean. The compiler checks the reference and the payload type, and
 * IDE renames update it.
 *
 * <p>Supported shapes: no arguments, one, two or three arguments, each optionally followed by a
 * {@link JobContext}. Several arguments are stored as a JSON array ({@link JobArguments}); each
 * must be serializable. Lambdas are rejected: use a method reference.
 */
public final class JobMethod {

    private static final Map<Class<?>, String> JOB_TYPES = new ConcurrentHashMap<>();

    private JobMethod() {
    }

    @FunctionalInterface
    public interface NoArgs<T> extends Serializable {
        void run(T target) throws Exception;
    }

    @FunctionalInterface
    public interface WithContext<T> extends Serializable {
        void run(T target, JobContext context) throws Exception;
    }

    @FunctionalInterface
    public interface WithPayload<T, P> extends Serializable {
        void run(T target, @Nullable P payload) throws Exception;
    }

    @FunctionalInterface
    public interface WithPayloadAndContext<T, P> extends Serializable {
        void run(T target, @Nullable P payload, JobContext context) throws Exception;
    }

    @FunctionalInterface
    public interface WithTwoArgs<T, A, B> extends Serializable {
        void run(T target, @Nullable A a, @Nullable B b) throws Exception;
    }

    @FunctionalInterface
    public interface WithTwoArgsAndContext<T, A, B> extends Serializable {
        void run(T target, @Nullable A a, @Nullable B b, JobContext context) throws Exception;
    }

    @FunctionalInterface
    public interface WithThreeArgs<T, A, B, C> extends Serializable {
        void run(T target, @Nullable A a, @Nullable B b, @Nullable C c) throws Exception;
    }

    @FunctionalInterface
    public interface WithThreeArgsAndContext<T, A, B, C> extends Serializable {
        void run(T target, @Nullable A a, @Nullable B b, @Nullable C c, JobContext context)
                throws Exception;
    }

    /**
     * The job type of the method a reference points to.
     *
     * @throws IllegalArgumentException if it is a lambda or the method is not a job
     */
    public static String jobTypeOf(Serializable reference) {
        // Each reference in the source code has its own class, so this cache stays small.
        return JOB_TYPES.computeIfAbsent(reference.getClass(), type -> resolve(reference));
    }

    private static String resolve(Serializable reference) {
        SerializedLambda lambda;
        try {
            Method writeReplace = reference.getClass().getDeclaredMethod("writeReplace");
            writeReplace.setAccessible(true);
            lambda = (SerializedLambda) writeReplace.invoke(reference);
        } catch (ReflectiveOperationException | RuntimeException e) {
            throw new IllegalArgumentException("Not a method reference: " + reference, e);
        }
        if (lambda.getImplMethodName().startsWith("lambda$")) {
            throw new IllegalArgumentException("Use a method reference such as "
                    + "EmailJobs::sendWelcome instead of a lambda");
        }
        int kind = lambda.getImplMethodKind();
        if (kind != MethodHandleInfo.REF_invokeVirtual
                && kind != MethodHandleInfo.REF_invokeInterface) {
            throw new IllegalArgumentException("Job methods are instance methods of a bean: "
                    + lambda.getImplClass() + "::" + lambda.getImplMethodName());
        }
        ClassLoader loader = reference.getClass().getClassLoader();
        Class<?> declaring = load(lambda.getImplClass().replace('/', '.'), loader);
        Method method = find(declaring, lambda.getImplMethodName(),
                lambda.getImplMethodSignature());
        // The receiver type as written (Sub::method), not where the method is declared.
        Class<?> receiver = MethodType.fromMethodDescriptorString(
                lambda.getInstantiatedMethodType(), loader).parameterType(0);
        return JobTypes.nameOf(method, receiver);
    }

    private static Class<?> load(String name, ClassLoader loader) {
        try {
            return Class.forName(name, false, loader);
        } catch (ClassNotFoundException e) {
            throw new IllegalArgumentException("Cannot load " + name, e);
        }
    }

    private static Method find(Class<?> type, String name, String descriptor) {
        for (Method method : type.getDeclaredMethods()) {
            if (method.getName().equals(name) && MethodType.methodType(method.getReturnType(),
                    method.getParameterTypes()).toMethodDescriptorString().equals(descriptor)) {
                return method;
            }
        }
        throw new IllegalArgumentException("Method " + name + descriptor + " not found in "
                + type.getName());
    }
}

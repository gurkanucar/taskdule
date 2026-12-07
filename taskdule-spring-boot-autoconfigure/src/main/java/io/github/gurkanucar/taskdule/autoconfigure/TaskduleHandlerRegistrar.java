package io.github.gurkanucar.taskdule.autoconfigure;

import io.github.gurkanucar.taskdule.core.job.Job;
import io.github.gurkanucar.taskdule.core.job.JobHandler;
import io.github.gurkanucar.taskdule.core.job.JobOptions;
import io.github.gurkanucar.taskdule.core.recurring.RecurringJob;
import io.github.gurkanucar.taskdule.core.recurring.RecurringJobDefinition;
import io.github.gurkanucar.taskdule.core.recurring.RecurringJobs;
import io.github.gurkanucar.taskdule.core.worker.JobHandlerRegistry;
import java.lang.reflect.Method;
import java.time.ZoneId;
import java.util.Map;
import org.springframework.aop.framework.autoproxy.AutoProxyUtils;
import org.springframework.aop.scope.ScopedProxyUtils;
import org.springframework.aop.support.AopUtils;
import org.springframework.beans.factory.BeanFactory;
import org.springframework.beans.factory.BeanFactoryAware;
import org.springframework.beans.factory.SmartInitializingSingleton;
import org.springframework.beans.factory.config.ConfigurableListableBeanFactory;
import org.springframework.context.ApplicationListener;
import org.springframework.context.event.ContextRefreshedEvent;
import org.springframework.core.MethodIntrospector;
import org.springframework.core.annotation.AnnotatedElementUtils;
import org.springframework.util.ClassUtils;

/**
 * Registers, once all singletons exist, every {@link JobHandler} bean, every bean method
 * annotated with {@link Job}, and the schedules of {@link RecurringJob} methods. Methods are invoked through the bean (its proxy, if
 * any), so annotations such as {@code @Transactional} on them apply.
 */
public final class TaskduleHandlerRegistrar implements SmartInitializingSingleton,
        BeanFactoryAware, ApplicationListener<ContextRefreshedEvent> {

    private final JobHandlerRegistry registry;
    private final RecurringJobs recurringJobs;
    private ConfigurableListableBeanFactory beanFactory;

    public TaskduleHandlerRegistrar(JobHandlerRegistry registry,
            RecurringJobs recurringJobs) {
        this.registry = registry;
        this.recurringJobs = recurringJobs;
    }

    @Override
    public void setBeanFactory(BeanFactory beanFactory) {
        this.beanFactory = (ConfigurableListableBeanFactory) beanFactory;
    }

    /** Startup is over, also on instances without a worker: no new job types from now on. */
    @Override
    public void onApplicationEvent(ContextRefreshedEvent event) {
        registry.seal();
    }

    @Override
    public void afterSingletonsInstantiated() {
        for (String name : beanFactory.getBeanDefinitionNames()) {
            if (ScopedProxyUtils.isScopedTarget(name)
                    || beanFactory.getBeanDefinition(name).isAbstract()) {
                continue;
            }
            Class<?> type = AutoProxyUtils.determineTargetClass(beanFactory, name);
            if (type == null) {
                type = beanFactory.getType(name, false);
            }
            if (type == null) {
                continue;
            }
            Class<?> userClass = ClassUtils.getUserClass(type);
            Map<Method, Job> methods = MethodIntrospector.selectMethods(userClass,
                    (MethodIntrospector.MetadataLookup<Job>) method ->
                            AnnotatedElementUtils.findMergedAnnotation(method,
                                    Job.class));
            Map<Method, RecurringJob> recurring = MethodIntrospector.selectMethods(userClass,
                    (MethodIntrospector.MetadataLookup<RecurringJob>) method ->
                            AnnotatedElementUtils.findMergedAnnotation(method,
                                    RecurringJob.class));
            boolean handler = JobHandler.class.isAssignableFrom(userClass);
            if (!handler && methods.isEmpty() && recurring.isEmpty()) {
                continue;
            }
            Object bean = beanFactory.getBean(name);
            if (handler) {
                registry.register(AopUtils.getTargetClass(bean), (JobHandler<?, ?>) bean);
            }
            methods.forEach((method, definition) -> registry.registerMethod(bean,
                    AopUtils.selectInvocableMethod(method, bean.getClass()), definition,
                    userClass));
            recurring.forEach((method, schedule) -> registerRecurring(bean, method, schedule,
                    methods.get(method)));
        }
    }

    private void registerRecurring(Object bean, Method method, RecurringJob schedule,
            Job definition) {
        String jobType;
        if (definition != null && !definition.name().isBlank()) {
            jobType = definition.name(); // already registered with its options
        } else if (definition != null) {
            throw new IllegalStateException("@Job on recurring method " + method
                    + " needs a name");
        } else {
            jobType = schedule.id();
            registry.registerMethod(bean, AopUtils.selectInvocableMethod(method, bean.getClass()),
                    jobType, JobOptions.NONE);
        }
        boolean hasCron = !schedule.cron().isBlank();
        boolean hasEvery = !schedule.every().isBlank();
        if (hasCron == hasEvery) {
            throw new IllegalStateException("@RecurringJob on " + method
                    + " needs exactly one of cron and every");
        }
        RecurringJobDefinition.Builder<Object> builder =
                RecurringJobDefinition.builder(schedule.id(), jobType)
                        .zone(ZoneId.of(schedule.zone()))
                        .misfirePolicy(schedule.misfirePolicy())
                        .overlapPolicy(schedule.overlapPolicy());
        if (hasCron) {
            builder.cron(schedule.cron());
        } else {
            builder.every(JobOptions.parseDuration(schedule.every()));
        }
        recurringJobs.register(builder.build());
    }
}

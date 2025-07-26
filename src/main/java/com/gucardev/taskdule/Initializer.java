package com.gucardev.taskdule;

import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.CommandLineRunner;
import org.springframework.cache.annotation.EnableCaching;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.EnableAspectJAutoProxy;
import org.springframework.kafka.annotation.EnableKafka;
import org.springframework.stereotype.Component;

// ╔═══════════════════════════════════════════╗
// ║    TODO: Add required annotations here    ║
// ╚═══════════════════════════════════════════╝
//
@EnableKafka
@EnableCaching
@EnableAspectJAutoProxy(proxyTargetClass = true)
//
@Slf4j
@Component
@Configuration
public class Initializer implements CommandLineRunner {
    @Override
    public void run(String... args) throws Exception {
        log.info("project started");
    }
}

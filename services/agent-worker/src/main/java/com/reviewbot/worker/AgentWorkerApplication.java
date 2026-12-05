package com.reviewbot.worker;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;

@SpringBootApplication(scanBasePackages = {"com.reviewbot.worker", "com.reviewbot.agent"})
public class AgentWorkerApplication {
    public static void main(String[] args) {
        SpringApplication.run(AgentWorkerApplication.class, args);
    }
}

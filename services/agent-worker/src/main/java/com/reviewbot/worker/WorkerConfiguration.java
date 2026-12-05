package com.reviewbot.worker;

import com.reviewbot.common.config.ReviewBotProperties;
import com.reviewbot.common.kafka.KafkaTopics;
import com.reviewbot.common.model.AgentType;
import com.reviewbot.github.FixtureGithubClient;
import com.reviewbot.github.GithubAppAuthenticator;
import com.reviewbot.github.GithubClient;
import com.reviewbot.github.HttpGithubClient;
import com.reviewbot.github.PemKeys;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.client.RestClient;

import java.nio.file.Path;

@Configuration
public class WorkerConfiguration {
    @Bean
    public String agentTopic(ReviewBotProperties properties) {
        return KafkaTopics.taskTopic(AgentType.fromWire(properties.getAgent().getType()));
    }

    @Bean
    public String agentGroup(ReviewBotProperties properties) {
        return "agent-" + properties.getAgent().getType();
    }

    @Bean
    public GithubClient githubClient(ReviewBotProperties properties) {
        var github = properties.getGithub();
        if ("app".equalsIgnoreCase(github.getMode())) {
            var key = PemKeys.read(Path.of(github.getPrivateKeyPath()));
            var rest = RestClient.builder().baseUrl(github.getApiBaseUrl()).build();
            return new HttpGithubClient(github.getApiBaseUrl(), new GithubAppAuthenticator(github.getAppId(), key, rest),
                    github.getInstallationId());
        }
        return new FixtureGithubClient(Path.of(github.getFixtureRoot()));
    }
}

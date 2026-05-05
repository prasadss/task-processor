package com.scalable.task_worker.config;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import software.amazon.awssdk.auth.credentials.AwsBasicCredentials;
import software.amazon.awssdk.auth.credentials.StaticCredentialsProvider;
import software.amazon.awssdk.regions.Region;
import software.amazon.awssdk.services.sqs.SqsClient;

import java.net.URI;

@Configuration
public class AwsClientConfig {

    @Bean
    public SqsClient sqsClient(AppProperties appProperties) {
        return SqsClient.builder()
                .region(Region.of(appProperties.getAws().getRegion()))
                .endpointOverride(URI.create(appProperties.getAws().getEndpoint()))
                .credentialsProvider(StaticCredentialsProvider.create(
                        AwsBasicCredentials.create(
                                appProperties.getAws().getAccessKey(),
                                appProperties.getAws().getSecretKey()
                        )
                ))
                .build();
    }
}

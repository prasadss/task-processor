package com.scalable.task_manager_service.config;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import software.amazon.awssdk.auth.credentials.AwsBasicCredentials;
import software.amazon.awssdk.auth.credentials.StaticCredentialsProvider;
import software.amazon.awssdk.regions.Region;
import software.amazon.awssdk.services.dynamodb.DynamoDbClient;
import software.amazon.awssdk.services.sqs.SqsClient;

import java.net.URI;

@Configuration
public class AwsClientConfig {

    @Bean
    public SqsClient sqsClient(AppProperties appConfig) {
        return SqsClient.builder()
                .region(Region.of(appConfig.getAws().getRegion()))
                .endpointOverride(URI.create(appConfig.getAws().getEndpoint()))
                .credentialsProvider(StaticCredentialsProvider.create(
                        AwsBasicCredentials.create(
                                appConfig.getAws().getAccessKey(),
                                appConfig.getAws().getSecretKey()
                        )
                ))
                .build();
    }

    @Bean
    public DynamoDbClient dynamoDbClient(AppProperties appProperties) {
        return DynamoDbClient.builder()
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

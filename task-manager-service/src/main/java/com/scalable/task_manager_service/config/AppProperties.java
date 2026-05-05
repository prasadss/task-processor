package com.scalable.task_manager_service.config;

import lombok.Getter;
import lombok.Setter;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

/**
 * Strongly-typed application properties.
 */
@Getter
@Setter
@Component
@ConfigurationProperties(prefix = "app")
public class AppProperties {
    private Aws aws = new Aws();
    private Sqs sqs = new Sqs();
    private DynamoDb dynamodb = new DynamoDb();

    @Getter
    @Setter
    public static class Aws {
        private String region;
        private String endpoint;
        private String accessKey;
        private String secretKey;
    }

    @Getter
    @Setter
    public static class Sqs {
        private String tasksQueueUrl;
        private String resultsQueueUrl;
    }

    @Getter
    @Setter
    public static class DynamoDb {
        private String tasksTable;
    }
}

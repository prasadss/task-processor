package com.scalable.task_worker.config;

import lombok.Getter;
import lombok.Setter;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

@Getter
@Setter
@Component
@ConfigurationProperties(prefix = "app")
public class AppProperties {
    private Aws aws = new Aws();
    private Sqs sqs = new Sqs();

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
        private long pollIntervalMs = 2000;
    }
}

package com.scalable.task_worker;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.scheduling.annotation.EnableScheduling;

@EnableScheduling
@SpringBootApplication
public class TaskWorkerApplication {

	public static void main(String[] args) {
		SpringApplication.run(TaskWorkerApplication.class, args);
	}

}

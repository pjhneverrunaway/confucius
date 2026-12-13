package com.pjh.confucius;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.scheduling.annotation.EnableScheduling;

/** @EnableScheduling drives ReadSeqFlushScheduler's periodic flush (003-unread-tracking research.md §5). */
@SpringBootApplication
@EnableScheduling
public class ConfuciusApplication {

	public static void main(String[] args) {
		SpringApplication.run(ConfuciusApplication.class, args);
	}

}

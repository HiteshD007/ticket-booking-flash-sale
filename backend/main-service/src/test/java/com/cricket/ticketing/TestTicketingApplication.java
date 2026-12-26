package com.cricket.ticketing;

import org.springframework.boot.SpringApplication;

public class TestTicketingApplication {

	public static void main(String[] args) {
		System.setProperty("replica.enabled", "false");   // the Testcontainers database has no replica
		SpringApplication.from(TicketingApplication::main).with(TestcontainersConfiguration.class).run(args);
	}

}

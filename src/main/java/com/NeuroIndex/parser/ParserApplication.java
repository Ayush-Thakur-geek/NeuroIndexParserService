package com.NeuroIndex.parser;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.autoconfigure.domain.EntityScan;
import org.springframework.data.jpa.repository.config.EnableJpaAuditing;
import org.springframework.data.jpa.repository.config.EnableJpaRepositories;

@SpringBootApplication
@EnableJpaAuditing
@EntityScan({"com.NeuroIndex.entity.models", "com.NeuroIndex.parser.persistence"})
@EnableJpaRepositories(basePackages = {"com.NeuroIndex.parser.repositories", "com.NeuroIndex.auth.repositories"})
public class ParserApplication {

	public static void main(String[] args) {
		SpringApplication.run(ParserApplication.class, args);
	}

}

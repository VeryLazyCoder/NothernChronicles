package ru.practicum.gwint_backend;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import ru.practicum.gwint_backend.config.AppProperties;

@SpringBootApplication
@EnableConfigurationProperties(AppProperties.class)
public class GwintBackendApplication {

	public static void main(String[] args) {
		SpringApplication.run(GwintBackendApplication.class, args);
	}

}

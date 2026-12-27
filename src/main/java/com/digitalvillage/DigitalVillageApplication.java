package com.digitalvillage;

import java.io.IOException;
import com.digitalvillage.operations.IdentityOperatorCommand;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;

/**
 * Boots the Digital Village modular monolith.
 */
@SpringBootApplication
public class DigitalVillageApplication {

	/**
	 * Starts the Spring Boot application.
	 *
	 * @param args command-line arguments supplied to Spring Boot
	 * @throws IOException if operator secret input cannot be read
	 */
	public static void main(String[] args) throws IOException {
		if (args.length > 0 && ("identity-bootstrap".equals(args[0]) || "identity-provision-satnavari".equals(args[0]))) {
			IdentityOperatorCommand.run(args);
			return;
		}
		SpringApplication.run(DigitalVillageApplication.class, args);
	}

}

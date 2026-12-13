package com.relay;

import java.util.TimeZone;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.context.properties.ConfigurationPropertiesScan;
import org.springframework.scheduling.annotation.EnableScheduling;

@SpringBootApplication
@ConfigurationPropertiesScan
@EnableScheduling
public class RelayApplication {

	public static void main(String[] args) {
		// The server runs in UTC however it's launched (jar, IDE, Gradle). Besides being best practice,
		// it stops the JDBC driver sending the OS zone name to Postgres, which rejects legacy names
		// such as Windows' "Asia/Calcutta".
		TimeZone.setDefault(TimeZone.getTimeZone("UTC"));
		SpringApplication.run(RelayApplication.class, args);
	}

}

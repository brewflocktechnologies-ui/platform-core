package com.brewflock.platformservice;

import com.brewflock.platformservice.allocation.*;
import org.springframework.aot.hint.annotation.RegisterReflectionForBinding;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.context.annotation.ImportRuntimeHints;

@ImportRuntimeHints(AllocationHints.class)
@SpringBootApplication
@RegisterReflectionForBinding({
		AllocationController.AvailableAgentsResponse.class,
		AllocationController.ErrorResponse.class,
		// add every other nested record from the controller here
		AssignmentResult.class,
		BulkAssignmentResult.class,
		AllocationQueueStatus.class
})
public class PlatformServiceApplication {

	public static void main(String[] args) {
		SpringApplication.run(PlatformServiceApplication.class, args);
	}
}
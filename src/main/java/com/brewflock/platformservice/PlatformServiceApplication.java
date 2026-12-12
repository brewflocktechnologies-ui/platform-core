package com.brewflock.platformservice;

import com.brewflock.platformservice.allocation.AgentView;
import com.brewflock.platformservice.allocation.AllocationHints;
import com.brewflock.platformservice.allocation.AllocationQueueStatus;
import com.brewflock.platformservice.allocation.AssignmentResult;
import com.brewflock.platformservice.allocation.BulkAssignmentResult;
import com.brewflock.platformservice.allocation.ConversationView;
import org.springframework.aot.hint.annotation.RegisterReflectionForBinding;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.context.annotation.ImportRuntimeHints;

// Native image: records nested in AllocationController are registered by AllocationHints;
// every other type that is written to or read from JSON must be listed here.
@ImportRuntimeHints(AllocationHints.class)
@SpringBootApplication
@RegisterReflectionForBinding({
		AssignmentResult.class,
		BulkAssignmentResult.class,
		AllocationQueueStatus.class,
		AgentView.class,
		ConversationView.class
})
public class PlatformServiceApplication {

	public static void main(String[] args) {
		SpringApplication.run(PlatformServiceApplication.class, args);
	}
}

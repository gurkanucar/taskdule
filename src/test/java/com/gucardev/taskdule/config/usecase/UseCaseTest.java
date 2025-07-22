package com.gucardev.taskdule.config.usecase;

import com.gucardev.taskdule.infrastructure.usecase.UseCase;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class UseCaseTest {

    // Simple parameter record
    record UserRequest(String name) {
    }

    // Case 1: Extends UseCase<String, UserRequest> -> Overrides execute(params)
    static class CreateUserUseCase extends UseCase<String, UserRequest> {
        @Override
        public String execute(UserRequest params) {
            return "User created: " + params.name();
        }
    }

    // Case 2: Extends UseCase<Void, UserRequest> -> Overrides executeVoid(params)
    static class LogUserUseCase extends UseCase<Void, UserRequest> {
        public String loggedMessage; // For testing

        @Override
        public void executeVoid(UserRequest params) {
            loggedMessage = "Logged: " + params.name();
        }
    }

    // Case 3: Extends UseCase<String, Void> -> Overrides execute()
    static class GetSystemStatusUseCase extends UseCase<String, Void> {
        @Override
        public String execute() {
            return "System is running";
        }
    }

    // Case 4: Extends UseCase<Void, Void> -> Overrides executeVoid()
    static class CleanupUseCase extends UseCase<Void, Void> {
        public boolean cleanupExecuted = false; // For testing

        @Override
        public void executeVoid() {
            cleanupExecuted = true;
        }
    }

    @Test
    void testAllUseCasesVariations() {
        // Test Case 1: Call execute(params)
        var createUserUseCase = new CreateUserUseCase();
        var userRequest = new UserRequest("John Doe");
        String result = createUserUseCase.execute(userRequest);
        assertEquals("User created: John Doe", result);

        // Test Case 2: Call executeVoid(params)
        var logUserUseCase = new LogUserUseCase();
        logUserUseCase.executeVoid(userRequest);
        assertEquals("Logged: John Doe", logUserUseCase.loggedMessage);

        // Test Case 3: Call execute()
        var systemStatusUseCase = new GetSystemStatusUseCase();
        String status = systemStatusUseCase.execute();
        assertEquals("System is running", status);

        // Test Case 4: Call executeVoid()
        var cleanupUseCase = new CleanupUseCase();
        cleanupUseCase.executeVoid();
        assertTrue(cleanupUseCase.cleanupExecuted);
    }


}
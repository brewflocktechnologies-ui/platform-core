package com.brewflock.platformservice.allocation;

/** The agent, conversation or other resource does not exist within the request's tenant. */
public class ResourceNotFoundException extends RuntimeException {
    public ResourceNotFoundException(String message) {
        super(message);
    }
}

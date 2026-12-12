package com.brewflock.platformservice.allocation;

public class AllocationException extends RuntimeException {
    public AllocationException(String message) {
        super(message);
    }

    public AllocationException(String message, Throwable cause) {
        super(message, cause);
    }
}

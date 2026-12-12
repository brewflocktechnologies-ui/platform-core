package com.brewflock.platformservice.tenant;

/** The request does not say which tenant it is for. */
public class TenantRequiredException extends RuntimeException {
    public TenantRequiredException(String message) {
        super(message);
    }
}

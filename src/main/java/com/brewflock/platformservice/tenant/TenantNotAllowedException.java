package com.brewflock.platformservice.tenant;

/** The request names a tenant that does not exist or is not active. */
public class TenantNotAllowedException extends RuntimeException {
    public TenantNotAllowedException(String message) {
        super(message);
    }
}

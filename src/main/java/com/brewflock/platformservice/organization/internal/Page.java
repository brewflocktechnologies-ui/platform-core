package com.brewflock.platformservice.organization.internal;

import java.util.List;

record Page<T>(List<T> items, int page, int size, long total) {
}

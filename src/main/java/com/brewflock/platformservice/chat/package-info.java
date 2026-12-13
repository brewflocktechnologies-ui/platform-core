/**
 * Human-to-human chat: conversations, messages, queues and realtime notification. Exposes nothing to
 * other modules; it drives allocation through its public services and listens to its events.
 */
@org.springframework.modulith.ApplicationModule(allowedDependencies = {"allocation", "tenant"})
package com.brewflock.platformservice.chat;

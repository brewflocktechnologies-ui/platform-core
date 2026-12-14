/** Human chat: setup, the widget's customers, conversations and messages. Nothing depends on it. */
@org.springframework.modulith.ApplicationModule(displayName = "Chat",
        allowedDependencies = {"identity", "tenancy", "authorization", "entitlement", "feature", "problem"})
package com.brewflock.platformservice.chat;

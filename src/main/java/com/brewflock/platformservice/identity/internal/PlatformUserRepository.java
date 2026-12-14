package com.brewflock.platformservice.identity.internal;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.UUID;

interface PlatformUserRepository extends JpaRepository<PlatformUser, UUID> {
}

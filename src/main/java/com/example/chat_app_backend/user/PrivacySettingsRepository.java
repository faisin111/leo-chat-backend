package com.example.chat_app_backend.user;

import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;

public interface PrivacySettingsRepository extends JpaRepository<PrivacySettings, UUID> {}

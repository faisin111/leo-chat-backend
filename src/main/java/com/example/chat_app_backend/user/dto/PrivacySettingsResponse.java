package com.example.chat_app_backend.user.dto;

import java.time.Instant;

public record PrivacySettingsResponse(
    String lastSeenVisibility,
    String onlineStatusVisibility,
    boolean readReceiptsEnabled,
    String callPermission,
    Instant updatedAt) {}

package com.example.chat_app_backend.user.dto;

import jakarta.validation.constraints.Pattern;

public record UpdatePrivacySettingsRequest(
    @Pattern(regexp = "EVERYONE|CONTACTS|NOBODY", message = "Invalid last-seen visibility")
        String lastSeenVisibility,
    @Pattern(regexp = "EVERYONE|CONTACTS|NOBODY", message = "Invalid online-status visibility")
        String onlineStatusVisibility,
    Boolean readReceiptsEnabled,
    @Pattern(regexp = "EVERYONE|CONTACTS|NOBODY", message = "Invalid call permission")
        String callPermission) {}

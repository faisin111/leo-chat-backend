package com.example.chat_app_backend.chat.message.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.Size;
import java.util.List;
import java.util.UUID;

public record ForwardMessageRequest(
    @NotEmpty @Size(max = 50) List<UUID> destinationConversationIds,
    @NotBlank @Size(max = 64) String clientMessageId) {}

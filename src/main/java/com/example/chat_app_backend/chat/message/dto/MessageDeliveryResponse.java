package com.example.chat_app_backend.chat.message.dto;

import com.example.chat_app_backend.chat.message.DeliveryState;
import java.time.Instant;
import java.util.UUID;

public record MessageDeliveryResponse(
    UUID messageId,
    UUID userId,
    DeliveryState state,
    Instant sentAt,
    Instant deliveredAt,
    Instant readAt) {}

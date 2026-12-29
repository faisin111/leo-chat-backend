package com.example.chat_app_backend.chat.message.dto;

import java.util.List;

public record MessageSearchPageResponse(
    List<MessageResponse> items, int page, int size, long total, boolean hasMore) {}

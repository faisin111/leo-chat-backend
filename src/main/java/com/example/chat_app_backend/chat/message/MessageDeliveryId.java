package com.example.chat_app_backend.chat.message;

import jakarta.persistence.Embeddable;
import java.io.Serializable;
import java.util.UUID;

@Embeddable
public class MessageDeliveryId implements Serializable {
  private UUID messageId;
  private UUID userId;

  public MessageDeliveryId() {}

  public MessageDeliveryId(UUID messageId, UUID userId) {
    this.messageId = messageId;
    this.userId = userId;
  }

  public UUID getMessageId() {
    return messageId;
  }

  public UUID getUserId() {
    return userId;
  }

  @Override
  public boolean equals(Object other) {
    if (this == other) return true;
    if (!(other instanceof MessageDeliveryId that)) return false;
    return java.util.Objects.equals(messageId, that.messageId)
        && java.util.Objects.equals(userId, that.userId);
  }

  @Override
  public int hashCode() {
    return java.util.Objects.hash(messageId, userId);
  }
}

package com.example.chat_app_backend.chat.message;

import jakarta.persistence.Column;
import jakarta.persistence.EmbeddedId;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Table;
import java.time.Instant;

@Entity
@Table(name = "message_deliveries")
public class MessageDelivery {
  @EmbeddedId private MessageDeliveryId id;

  @Enumerated(EnumType.STRING)
  @Column(nullable = false, length = 12)
  private DeliveryState state = DeliveryState.SENT;

  @Column(nullable = false)
  private Instant sentAt;

  private Instant deliveredAt;
  private Instant readAt;

  protected MessageDelivery() {}

  public MessageDelivery(MessageDeliveryId id, Instant sentAt) {
    this.id = id;
    this.sentAt = sentAt;
  }

  public MessageDeliveryId getId() {
    return id;
  }

  public DeliveryState getState() {
    return state;
  }

  public Instant getSentAt() {
    return sentAt;
  }

  public Instant getDeliveredAt() {
    return deliveredAt;
  }

  public Instant getReadAt() {
    return readAt;
  }

  public void markDelivered(Instant now) {
    if (state == DeliveryState.SENT) {
      state = DeliveryState.DELIVERED;
      deliveredAt = now;
    }
  }

  public void markRead(Instant now) {
    if (state != DeliveryState.READ) {
      if (deliveredAt == null) deliveredAt = now;
      state = DeliveryState.READ;
      readAt = now;
    }
  }
}

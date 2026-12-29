package com.example.chat_app_backend.chat.message;

import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;

public interface MessageDeliveryRepository
    extends JpaRepository<MessageDelivery, MessageDeliveryId> {
  Optional<MessageDelivery> findByIdMessageIdAndIdUserId(UUID messageId, UUID userId);

  List<MessageDelivery> findByIdMessageId(UUID messageId);

  List<MessageDelivery> findByIdMessageIdAndIdUserIdIn(UUID messageId, List<UUID> userIds);
}

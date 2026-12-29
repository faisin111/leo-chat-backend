package com.example.chat_app_backend.chat.message;

import jakarta.persistence.LockModeType;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface MessageRepository extends JpaRepository<Message, UUID> {
  long countByCreatedAtGreaterThanEqualAndCreatedAtLessThan(Instant from, Instant to);

  void deleteByConversationId(UUID conversationId);

  @Lock(LockModeType.PESSIMISTIC_WRITE)
  @Query("SELECT m FROM Message m WHERE m.id = :id")
  Optional<Message> lockById(@Param("id") UUID id);

  @Query(
      "SELECT m FROM Message m WHERE m.conversationId = :conversationId AND m.seq < :cursor ORDER BY m.seq DESC")
  List<Message> findHistory(
      @Param("conversationId") UUID conversationId,
      @Param("cursor") long cursor,
      Pageable pageable);

  @Query(
      "SELECT m FROM Message m WHERE m.conversationId = :conversationId AND m.seq > :cursor ORDER BY m.seq ASC")
  List<Message> findAfter(
      @Param("conversationId") UUID conversationId,
      @Param("cursor") long cursor,
      Pageable pageable);

  @Query(
      "SELECT m FROM Message m WHERE m.conversationId = :conversationId AND m.seq < :cursor AND m.deletedAt IS NULL AND lower(m.content) LIKE lower(concat('%', :query, '%')) ORDER BY m.seq DESC")
  List<Message> searchContent(
      @Param("conversationId") UUID conversationId,
      @Param("query") String query,
      @Param("cursor") long cursor,
      Pageable pageable);

  Optional<Message> findByConversationIdAndSenderIdAndClientMessageId(
      UUID conversationId, UUID senderId, String clientMessageId);

  Optional<Message> findFirstByConversationIdOrderBySeqDesc(UUID conversationId);

  Optional<Message> findFirstByConversationIdAndAiGeneratedTrueAndClientMessageId(
      UUID conversationId, String clientMessageId);

  List<Message> findByConversationIdAndSeqLessThanEqual(UUID conversationId, long seq);

  @Query(
      "SELECT m FROM Message m WHERE m.conversationId = :conversationId AND m.deletedAt IS NULL "
          + "AND (:query IS NULL OR lower(coalesce(m.content, '')) LIKE lower(concat('%', :query, '%'))) "
          + "AND (:type IS NULL OR m.type = :type) "
          + "AND (:senderId IS NULL OR m.senderId = :senderId) "
          + "AND (:fromTime IS NULL OR m.createdAt >= :fromTime) "
          + "AND (:toTime IS NULL OR m.createdAt < :toTime)")
  Page<Message> searchMessages(
      @Param("conversationId") UUID conversationId,
      @Param("query") String query,
      @Param("type") MessageType type,
      @Param("senderId") UUID senderId,
      @Param("fromTime") Instant fromTime,
      @Param("toTime") Instant toTime,
      Pageable pageable);
}

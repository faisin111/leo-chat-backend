package com.example.chat_app_backend.chat.message;

import com.example.chat_app_backend.chat.conversation.ConversationMember;
import com.example.chat_app_backend.chat.conversation.ConversationMemberRepository;
import com.example.chat_app_backend.chat.conversation.ConversationRepository;
import com.example.chat_app_backend.chat.conversation.ConversationService;
import com.example.chat_app_backend.chat.message.dto.AddReactionRequest;
import com.example.chat_app_backend.chat.message.dto.EditMessageRequest;
import com.example.chat_app_backend.chat.message.dto.ForwardMessageRequest;
import com.example.chat_app_backend.chat.message.dto.MessageAttachmentResponse;
import com.example.chat_app_backend.chat.message.dto.MessageDeliveryResponse;
import com.example.chat_app_backend.chat.message.dto.MessageReactionResponse;
import com.example.chat_app_backend.chat.message.dto.MessageReactionUserResponse;
import com.example.chat_app_backend.chat.message.dto.MessageReplyResponse;
import com.example.chat_app_backend.chat.message.dto.MessageResponse;
import com.example.chat_app_backend.chat.message.dto.MessageSearchPageResponse;
import com.example.chat_app_backend.chat.message.dto.ReadMessageRequest;
import com.example.chat_app_backend.chat.message.dto.SendMessageRequest;
import com.example.chat_app_backend.common.dto.CursorPageResponse;
import com.example.chat_app_backend.common.enums.ConversationMemberRole;
import com.example.chat_app_backend.common.enums.ConversationStatus;
import com.example.chat_app_backend.common.exception.BusinessRuleException;
import com.example.chat_app_backend.common.exception.ForbiddenException;
import com.example.chat_app_backend.common.exception.NotFoundException;
import com.example.chat_app_backend.notification.PushNotificationService;
import com.example.chat_app_backend.user.User;
import com.example.chat_app_backend.user.UserRepository;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.stream.Collectors;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;
import org.springframework.messaging.simp.SimpMessagingTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

@Service
public class MessageService {

  private final MessageRepository messageRepository;
  private final ConversationRepository conversationRepository;
  private final ConversationMemberRepository memberRepository;
  private final SimpMessagingTemplate messagingTemplate;
  private final ConversationService conversationService;
  private final MessageReactionRepository reactionRepository;
  private final MessageAttachmentRepository attachmentRepository;
  private final UserRepository userRepository;
  private final PushNotificationService pushNotificationService;
  private final MessageDeliveryRepository deliveryRepository;

  @Autowired
  public MessageService(
      MessageRepository messageRepository,
      ConversationRepository conversationRepository,
      ConversationMemberRepository memberRepository,
      SimpMessagingTemplate messagingTemplate,
      ConversationService conversationService,
      MessageReactionRepository reactionRepository,
      UserRepository userRepository,
      MessageAttachmentRepository attachmentRepository,
      PushNotificationService pushNotificationService,
      MessageDeliveryRepository deliveryRepository) {
    this.messageRepository = messageRepository;
    this.conversationRepository = conversationRepository;
    this.memberRepository = memberRepository;
    this.messagingTemplate = messagingTemplate;
    this.conversationService = conversationService;
    this.reactionRepository = reactionRepository;
    this.userRepository = userRepository;
    this.attachmentRepository = attachmentRepository;
    this.pushNotificationService = pushNotificationService;
    this.deliveryRepository = deliveryRepository;
  }

  /**
   * Backward-compatible constructor for unit tests and integrations not needing author metadata.
   */
  public MessageService(
      MessageRepository messageRepository,
      ConversationRepository conversationRepository,
      ConversationMemberRepository memberRepository,
      SimpMessagingTemplate messagingTemplate,
      ConversationService conversationService,
      MessageReactionRepository reactionRepository) {
    this(
        messageRepository,
        conversationRepository,
        memberRepository,
        messagingTemplate,
        conversationService,
        reactionRepository,
        null,
        null,
        null,
        null);
  }

  @Transactional
  public MessageResponse sendMessage(UUID senderId, UUID convId, SendMessageRequest request) {
    return sendMessage(senderId, convId, request, null);
  }

  /** Stores one idempotent call entry in the conversation history. */
  @Transactional
  public MessageResponse recordCallMessage(UUID senderId, UUID convId, UUID callId) {
    conversationService.assertActiveMember(senderId, convId);
    String clientMessageId = "call-" + callId;
    Optional<Message> existing =
        messageRepository.findByConversationIdAndSenderIdAndClientMessageId(
            convId, senderId, clientMessageId);
    if (existing.isPresent()) return mapToResponse(existing.get());

    Instant now = Instant.now();
    conversationRepository
        .lockById(convId)
        .orElseThrow(() -> new NotFoundException("Conversation not found"));
    conversationRepository.incrementSeqAndTimestamp(convId, now);
    long nextSeq =
        conversationRepository
            .getLastSeq(convId)
            .orElseThrow(() -> new NotFoundException("Conversation not found"));

    Message call = new Message();
    call.setConversationId(convId);
    call.setSenderId(senderId);
    call.setSeq(nextSeq);
    call.setClientMessageId(clientMessageId);
    call.setType(MessageType.CALL);
    call.setContent("Call");
    call.setCreatedAt(now);
    MessageResponse response = mapToResponse(messageRepository.saveAndFlush(call));
    createDeliveries(call, senderId, now);
    broadcastAfterCommit(convId, response);
    notifyMessageRecipients(convId, senderId, response);
    return response;
  }

  @Transactional
  public MessageResponse sendMessage(
      UUID senderId, UUID convId, SendMessageRequest request, String ackUsername) {
    conversationService.assertActiveMember(senderId, convId);
    if (request.conversationId() != null && !convId.equals(request.conversationId())) {
      throw new BusinessRuleException("Conversation ID does not match path");
    }
    MessageType type;
    try {
      type =
          request.type() == null
              ? MessageType.TEXT
              : MessageType.valueOf(request.type().toUpperCase(Locale.ROOT));
    } catch (IllegalArgumentException e) {
      throw new BusinessRuleException("Invalid message type");
    }
    if (type == MessageType.SYSTEM) throw new ForbiddenException("System messages are server-only");
    if (request.clientMessageId() == null
        || request.clientMessageId().isBlank()
        || request.clientMessageId().length() > 64
        || request.content() != null && request.content().length() > 4000) {
      throw new BusinessRuleException("Invalid message content or clientMessageId");
    }
    boolean hasAttachment = request.storageKey() != null && !request.storageKey().isBlank();
    if ((type == MessageType.TEXT && (request.content() == null || request.content().isBlank()))
        || (type != MessageType.TEXT && !hasAttachment)) {
      throw new BusinessRuleException("Content or uploaded attachment is required");
    }
    if (hasAttachment) validateAttachment(senderId, request);
    // Serialize retries and sequence allocation before looking up the idempotency key.
    var conversation =
        conversationRepository
            .lockById(convId)
            .orElseThrow(() -> new NotFoundException("Conversation not found"));
    if (conversation.getStatus() != null
        && !ConversationStatus.ACTIVE.name().equals(conversation.getStatus())) {
      throw new BusinessRuleException("This conversation is not accepting new messages");
    }
    Optional<Message> existing =
        messageRepository.findByConversationIdAndSenderIdAndClientMessageId(
            convId, senderId, request.clientMessageId());
    if (existing.isPresent()) {
      MessageResponse response = mapToResponse(existing.get());
      if (ackUsername != null)
        afterCommit(
            () -> messagingTemplate.convertAndSendToUser(ackUsername, "/queue/acks", response));
      return response;
    }

    if (hasAttachment
        && attachmentRepository != null
        && attachmentRepository.existsByStorageKey(request.storageKey().strip())) {
      throw new BusinessRuleException("This upload is already attached to a message");
    }
    Instant now = Instant.now();
    conversationRepository.incrementSeqAndTimestamp(convId, now);

    long nextSeq =
        conversationRepository
            .getLastSeq(convId)
            .orElseThrow(() -> new NotFoundException("Conversation not found"));

    Message msg = new Message();
    msg.setConversationId(convId);
    msg.setSenderId(senderId);
    msg.setSeq(nextSeq);
    msg.setClientMessageId(request.clientMessageId());
    if (request.replyToId() != null) {
      Message parent =
          messageRepository
              .findById(request.replyToId())
              .orElseThrow(() -> new NotFoundException("Reply message not found"));
      if (!convId.equals(parent.getConversationId()))
        throw new BusinessRuleException("Reply belongs to another conversation");
    }
    msg.setType(type);
    msg.setContent(request.content() == null ? null : request.content().strip());
    msg.setCreatedAt(now);
    msg.setReplyToId(request.replyToId());

    msg = messageRepository.saveAndFlush(msg);
    createDeliveries(msg, senderId, now);
    if (hasAttachment) {
      MessageAttachment attachment = new MessageAttachment();
      attachment.setMessageId(msg.getId());
      attachment.setStorageKey(request.storageKey().strip());
      attachment.setFileName(request.fileName());
      attachment.setMimeType(request.mimeType());
      attachment.setSizeBytes(request.sizeBytes());
      attachmentRepository.save(attachment);
    }
    // The sender has read their own message; it must not count as unread for them.
    memberRepository.advanceReadSeq(convId, senderId, nextSeq);
    MessageResponse response = mapToResponse(msg);
    if (ackUsername != null)
      afterCommit(
          () -> messagingTemplate.convertAndSendToUser(ackUsername, "/queue/acks", response));
    broadcastAfterCommit(convId, response);
    notifyMessageRecipients(convId, senderId, response);
    return response;
  }

  @Transactional
  public List<MessageResponse> forwardMessage(
      UUID senderId, UUID sourceMessageId, ForwardMessageRequest request) {
    Message source =
        messageRepository
            .findById(sourceMessageId)
            .orElseThrow(() -> new NotFoundException("Message not found"));
    conversationService.assertHistoryVisible(senderId, source.getConversationId());
    if (source.getDeletedAt() != null || source.getType() == MessageType.SYSTEM) {
      throw new BusinessRuleException("This message cannot be forwarded");
    }
    if (request.destinationConversationIds().stream().distinct().count()
        != request.destinationConversationIds().size()) {
      throw new BusinessRuleException("Duplicate destination conversation");
    }
    if (request.clientMessageId().length() > 61) {
      throw new BusinessRuleException("Forward clientMessageId must be at most 61 characters");
    }

    List<MessageResponse> forwarded = new ArrayList<>();
    int destinationIndex = 0;
    for (UUID destinationId : request.destinationConversationIds()) {
      conversationService.assertActiveMember(senderId, destinationId);
      if (source.getConversationId().equals(destinationId)) {
        throw new BusinessRuleException("Source and destination conversations must differ");
      }
      var conversation =
          conversationRepository
              .lockById(destinationId)
              .orElseThrow(() -> new NotFoundException("Destination conversation not found"));
      if (conversation.getStatus() != null
          && !ConversationStatus.ACTIVE.name().equals(conversation.getStatus())) {
        throw new BusinessRuleException("Destination conversation is not accepting messages");
      }
      conversationRepository.incrementSeqAndTimestamp(destinationId, Instant.now());
      long nextSeq =
          conversationRepository
              .getLastSeq(destinationId)
              .orElseThrow(() -> new NotFoundException("Destination conversation not found"));

      Message copy = new Message();
      copy.setConversationId(destinationId);
      copy.setSenderId(senderId);
      copy.setSeq(nextSeq);
      copy.setClientMessageId(request.clientMessageId() + "-" + destinationIndex++);
      copy.setType(source.getType());
      copy.setContent(source.getContent());
      copy.setForwarded(true);
      copy = messageRepository.saveAndFlush(copy);
      if (attachmentRepository != null) {
        for (MessageAttachment original : attachmentRepository.findByMessageId(sourceMessageId)) {
          MessageAttachment attachment = new MessageAttachment();
          attachment.setMessageId(copy.getId());
          attachment.setStorageKey(original.getStorageKey());
          attachment.setFileName(original.getFileName());
          attachment.setMimeType(original.getMimeType());
          attachment.setSizeBytes(original.getSizeBytes());
          attachment.setWidth(original.getWidth());
          attachment.setHeight(original.getHeight());
          attachmentRepository.save(attachment);
        }
      }
      Instant now = Instant.now();
      createDeliveries(copy, senderId, now);
      memberRepository.advanceReadSeq(destinationId, senderId, nextSeq);
      MessageResponse response = mapToResponse(copy);
      forwarded.add(response);
      broadcastAfterCommit(destinationId, response);
      notifyMessageRecipients(destinationId, senderId, response);
    }
    return forwarded;
  }

  @Transactional
  public MessageResponse sendAiMessage(UUID convId, String content) {
    return sendAiMessage(convId, content, "ai-" + UUID.randomUUID());
  }

  @Transactional
  public MessageResponse sendAiMessage(UUID convId, String content, String clientMessageId) {
    conversationRepository
        .lockById(convId)
        .orElseThrow(() -> new NotFoundException("Conversation not found"));
    Optional<Message> existing =
        messageRepository.findFirstByConversationIdAndAiGeneratedTrueAndClientMessageId(
            convId, clientMessageId);
    if (existing.isPresent()) return mapToResponse(existing.get());
    Instant now = Instant.now();
    conversationRepository.incrementSeqAndTimestamp(convId, now);
    long nextSeq =
        conversationRepository
            .getLastSeq(convId)
            .orElseThrow(() -> new NotFoundException("Conversation not found"));
    Message message = new Message();
    message.setConversationId(convId);
    message.setSenderId(null);
    message.setAiGenerated(true);
    message.setSeq(nextSeq);
    message.setClientMessageId(clientMessageId);
    message.setType(MessageType.TEXT);
    message.setContent(content);
    message.setCreatedAt(now);
    MessageResponse response = mapToResponse(messageRepository.saveAndFlush(message));
    broadcastAfterCommit(convId, response);
    return response;
  }

  /** An already stored AI answer for this idempotency key, if any. */
  @Transactional(readOnly = true)
  public Optional<MessageResponse> findAiResponse(UUID convId, String clientMessageId) {
    return messageRepository
        .findFirstByConversationIdAndAiGeneratedTrueAndClientMessageId(convId, clientMessageId)
        .map(this::mapToResponse);
  }

  /**
   * Soft-deletes an AI answer so it can be regenerated, and returns the user prompt it answered.
   * The deletion is broadcast like any other message delete.
   */
  @Transactional
  public Message retireAiMessage(UUID convId, UUID messageId) {
    conversationRepository
        .lockById(convId)
        .orElseThrow(() -> new NotFoundException("Conversation not found"));
    Message aiMessage =
        messageRepository
            .lockById(messageId)
            .orElseThrow(() -> new NotFoundException("Message not found"));
    if (!convId.equals(aiMessage.getConversationId()) || !aiMessage.isAiGenerated()) {
      throw new BusinessRuleException("Only an AI answer in this conversation can be regenerated");
    }
    if (aiMessage.getDeletedAt() != null) {
      throw new BusinessRuleException("This AI answer was already replaced");
    }
    Message prompt =
        messageRepository.findHistory(convId, aiMessage.getSeq(), PageRequest.of(0, 50)).stream()
            .filter(m -> !m.isAiGenerated() && m.getDeletedAt() == null)
            .filter(m -> m.getContent() != null && !m.getContent().isBlank())
            .findFirst()
            .orElseThrow(() -> new BusinessRuleException("No prompt found for this AI answer"));
    aiMessage.setDeletedAt(Instant.now());
    messageRepository.save(aiMessage);
    broadcastAfterCommit(convId, mapToResponse(aiMessage));
    return prompt;
  }

  @Transactional(readOnly = true)
  public CursorPageResponse<MessageResponse> getHistory(
      UUID userId, UUID convId, Long beforeSeq, Long afterSeq, int limit) {
    return getHistory(userId, convId, beforeSeq, afterSeq, limit, null);
  }

  @Transactional(readOnly = true)
  public CursorPageResponse<MessageResponse> getHistory(
      UUID userId, UUID convId, Long beforeSeq, Long afterSeq, int limit, String query) {
    conversationService.assertHistoryVisible(userId, convId);
    if (limit < 1
        || limit > 100
        || (beforeSeq != null && afterSeq != null)
        || (beforeSeq != null && beforeSeq <= 0)
        || (afterSeq != null && afterSeq < 0)) {
      throw new BusinessRuleException("Invalid history cursor or limit");
    }
    long safeCursor = (beforeSeq == null || beforeSeq <= 0) ? Long.MAX_VALUE : beforeSeq;
    Pageable page = PageRequest.of(0, limit + 1);
    List<Message> msgs =
        query != null && !query.isBlank()
            ? messageRepository.searchContent(convId, query.strip(), safeCursor, page)
            : afterSeq == null
                ? messageRepository.findHistory(convId, safeCursor, page)
                : messageRepository.findAfter(convId, afterSeq, page);
    List<MessageResponse> responses =
        msgs.stream().limit(limit).map(this::mapToResponse).collect(Collectors.toList());
    boolean hasMore = msgs.size() > limit;
    String nextCursor =
        responses.isEmpty() ? null : String.valueOf(responses.get(responses.size() - 1).seq());
    return new CursorPageResponse<>(responses, hasMore, nextCursor);
  }

  @Transactional(readOnly = true)
  public MessageSearchPageResponse searchMessages(
      UUID userId,
      UUID conversationId,
      String query,
      String typeValue,
      UUID senderId,
      Instant fromTime,
      Instant toTime,
      int page,
      int size) {
    conversationService.assertHistoryVisible(userId, conversationId);
    if (page < 0 || size < 1 || size > 100) {
      throw new BusinessRuleException("Invalid search page or size");
    }
    if (fromTime != null && toTime != null && !fromTime.isBefore(toTime)) {
      throw new BusinessRuleException("Search from must be before to");
    }
    MessageType type = null;
    if (typeValue != null && !typeValue.isBlank()) {
      try {
        type = MessageType.valueOf(typeValue.trim().toUpperCase(Locale.ROOT));
      } catch (IllegalArgumentException exception) {
        throw new BusinessRuleException("Invalid message type");
      }
    }
    String normalizedQuery = query == null || query.isBlank() ? null : query.strip();
    var results =
        messageRepository.searchMessages(
            conversationId,
            normalizedQuery,
            type,
            senderId,
            fromTime,
            toTime,
            PageRequest.of(page, size, Sort.by(Sort.Direction.DESC, "seq")));
    return new MessageSearchPageResponse(
        results.getContent().stream().map(this::mapToResponse).toList(),
        page,
        size,
        results.getTotalElements(),
        results.hasNext());
  }

  @Transactional
  public void readMessages(UUID userId, UUID convId, ReadMessageRequest request) {
    conversationService.assertActiveMember(userId, convId);
    long lastSeq =
        conversationRepository
            .getLastSeq(convId)
            .orElseThrow(() -> new NotFoundException("Conversation not found"));
    if (request.upToSeq() < 0 || request.upToSeq() > lastSeq)
      throw new BusinessRuleException("Read sequence out of range");
    memberRepository.advanceReadSeq(convId, userId, request.upToSeq());
    if (deliveryRepository == null) return;
    Instant now = Instant.now();
    messageRepository.findByConversationIdAndSeqLessThanEqual(convId, request.upToSeq()).stream()
        .map(message -> deliveryRepository.findByIdMessageIdAndIdUserId(message.getId(), userId))
        .flatMap(Optional::stream)
        .forEach(delivery -> delivery.markRead(now));
    deliveryRepository.flush();
  }

  @Transactional
  public void markDelivered(UUID userId, UUID messageId) {
    Message message =
        messageRepository
            .findById(messageId)
            .orElseThrow(() -> new NotFoundException("Message not found"));
    conversationService.assertActiveMember(userId, message.getConversationId());
    deliveryRepository
        .findByIdMessageIdAndIdUserId(messageId, userId)
        .ifPresent(
            delivery -> {
              delivery.markDelivered(Instant.now());
              deliveryRepository.save(delivery);
            });
  }

  @Transactional(readOnly = true)
  public List<MessageDeliveryResponse> getDeliveryStatus(UUID userId, UUID messageId) {
    Message message =
        messageRepository
            .findById(messageId)
            .orElseThrow(() -> new NotFoundException("Message not found"));
    conversationService.assertActiveMember(userId, message.getConversationId());
    if (!userId.equals(message.getSenderId()))
      throw new ForbiddenException("Only the sender can view delivery status");
    return deliveryRepository.findByIdMessageId(messageId).stream()
        .map(
            delivery ->
                new MessageDeliveryResponse(
                    messageId,
                    delivery.getId().getUserId(),
                    delivery.getState(),
                    delivery.getSentAt(),
                    delivery.getDeliveredAt(),
                    delivery.getReadAt()))
        .toList();
  }

  private void createDeliveries(Message message, UUID senderId, Instant sentAt) {
    if (deliveryRepository == null) return;
    memberRepository.findByIdConversationId(message.getConversationId()).stream()
        .filter(
            member -> member.getLeftAt() == null && !senderId.equals(member.getId().getUserId()))
        .map(
            member ->
                new MessageDelivery(
                    new MessageDeliveryId(message.getId(), member.getId().getUserId()), sentAt))
        .forEach(deliveryRepository::save);
  }

  @Transactional(readOnly = true)
  public MessageResponse getMessage(UUID userId, UUID id) {
    Message m =
        messageRepository.findById(id).orElseThrow(() -> new NotFoundException("Not found"));
    conversationService.assertHistoryVisible(userId, m.getConversationId());
    return mapToResponse(m);
  }

  @Transactional
  public MessageResponse editMessage(UUID userId, UUID id, EditMessageRequest request) {
    Message m =
        messageRepository.lockById(id).orElseThrow(() -> new NotFoundException("Not found"));
    conversationService.assertActiveMember(userId, m.getConversationId());
    if (m.getDeletedAt() != null) throw new BusinessRuleException("Message is deleted");
    if (!userId.equals(m.getSenderId())) throw new ForbiddenException("Not sender");

    if (m.getCreatedAt().plus(Duration.ofMinutes(15)).isBefore(Instant.now())) {
      throw new BusinessRuleException("Edit window expired");
    }

    m.setContent(request.content());
    m.setEditedAt(Instant.now());
    MessageResponse response = mapToResponse(messageRepository.save(m));
    broadcastAfterCommit(m.getConversationId(), response);
    return response;
  }

  @Transactional
  public void deleteMessage(UUID userId, UUID id) {
    Message m =
        messageRepository.lockById(id).orElseThrow(() -> new NotFoundException("Not found"));
    conversationService.assertActiveMember(userId, m.getConversationId());
    ConversationMember mem =
        memberRepository
            .findByIdConversationIdAndIdUserId(m.getConversationId(), userId)
            .orElseThrow(() -> new ForbiddenException("Not a member"));

    // AI messages have no sender; only owners/admins may delete them.
    if (!userId.equals(m.getSenderId())
        && !"OWNER".equals(mem.getRole())
        && !ConversationMemberRole.ADMIN.name().equals(mem.getRole())) {
      throw new ForbiddenException("Not authorized");
    }

    m.setDeletedAt(Instant.now());
    messageRepository.save(m);
    broadcastAfterCommit(m.getConversationId(), mapToResponse(m));
  }

  @Transactional
  public void addReaction(UUID userId, UUID id, AddReactionRequest request) {
    Message message =
        messageRepository.lockById(id).orElseThrow(() -> new NotFoundException("Not found"));
    conversationService.assertActiveMember(userId, message.getConversationId());
    if (message.getDeletedAt() != null) throw new BusinessRuleException("Message is deleted");
    if (request.emoji() == null || request.emoji().isBlank() || request.emoji().length() > 16)
      throw new BusinessRuleException("Invalid emoji");
    MessageReaction reaction = new MessageReaction();
    reaction.setMessageId(id);
    reaction.setUserId(userId);
    reaction.setEmoji(request.emoji());
    reactionRepository.save(reaction);
    if (pushNotificationService != null
        && userRepository != null
        && message.getSenderId() != null
        && !userId.equals(message.getSenderId())) {
      User reactor = userRepository.findById(userId).orElse(null);
      if (reactor != null) {
        afterCommit(
            () ->
                pushNotificationService.sendReactionNotification(
                    message.getSenderId(),
                    message.getId(),
                    message.getConversationId(),
                    reactor.getDisplayName(),
                    request.emoji()));
      }
    }
    broadcastAfterCommit(message.getConversationId(), mapToResponse(message));
  }

  @Transactional
  public void removeReaction(UUID userId, UUID id, String emoji) {
    Message message =
        messageRepository.lockById(id).orElseThrow(() -> new NotFoundException("Not found"));
    conversationService.assertActiveMember(userId, message.getConversationId());
    reactionRepository.deleteById(new MessageReaction.MessageReactionId(id, userId, emoji));
    broadcastAfterCommit(message.getConversationId(), mapToResponse(message));
  }

  private void broadcastAfterCommit(UUID conversationId, MessageResponse response) {
    afterCommit(
        () -> messagingTemplate.convertAndSend("/topic/conversations." + conversationId, response));
  }

  private void notifyMessageRecipients(
      UUID conversationId, UUID senderId, MessageResponse response) {
    if (pushNotificationService == null || userRepository == null || "CALL".equals(response.type()))
      return;
    for (ConversationMember member : memberRepository.findByIdConversationId(conversationId)) {
      UUID recipientId = member.getId().getUserId();
      if (recipientId.equals(senderId) || member.getLeftAt() != null) continue;
      User sender = userRepository.findById(senderId).orElse(null);
      if (sender == null) continue;
      String preview = notificationPreview(response.type(), response.content());
      afterCommit(
          () ->
              pushNotificationService.sendMessageNotification(
                  recipientId,
                  response.id(),
                  conversationId,
                  senderId,
                  sender.getDisplayName(),
                  response.type(),
                  preview));
    }
  }

  private String notificationPreview(String type, String content) {
    if (content != null && !content.isBlank() && "TEXT".equals(type)) return content;
    return switch (type) {
      case "IMAGE" -> "Sent an image";
      case "VOICE" -> "Sent a voice message";
      case "FILE" -> "Sent a file";
      case "CALL" -> "Started a call";
      default -> "Sent a message";
    };
  }

  private void afterCommit(Runnable action) {
    TransactionSynchronizationManager.registerSynchronization(
        new TransactionSynchronization() {
          @Override
          public void afterCommit() {
            action.run();
          }
        });
  }

  private MessageResponse mapToResponse(Message m) {
    User sender = findUser(m.getSenderId());
    MessageReplyResponse reply = null;
    if (m.getReplyToId() != null) {
      Message parent = messageRepository.findById(m.getReplyToId()).orElse(null);
      if (parent != null) {
        User parentSender = findUser(parent.getSenderId());
        reply =
            new MessageReplyResponse(
                parent.getId(),
                parent.getSenderId(),
                parentSender == null ? null : parentSender.getUsername(),
                parentSender == null ? null : parentSender.getDisplayName(),
                parent.getDeletedAt() == null ? parent.getContent() : null,
                parent.getDeletedAt() != null);
      }
    }
    return new MessageResponse(
        m.getId(),
        m.getConversationId(),
        m.getSenderId(),
        m.isAiGenerated(),
        m.isForwarded(),
        sender == null ? null : sender.getUsername(),
        sender == null ? null : sender.getDisplayName(),
        m.getSeq(),
        m.getClientMessageId(),
        m.getType().name(),
        m.getDeletedAt() == null ? m.getContent() : null,
        m.getReplyToId(),
        reply,
        mapReactions(m.getId()),
        m.getCreatedAt(),
        m.getEditedAt(),
        m.getDeletedAt(),
        m.getDeletedAt() != null,
        m.getDeletedAt() == null ? mapAttachments(m.getId()) : List.of());
  }

  private List<MessageAttachmentResponse> mapAttachments(UUID messageId) {
    if (attachmentRepository == null) return List.of();
    return attachmentRepository.findByMessageId(messageId).stream()
        .map(
            attachment ->
                new MessageAttachmentResponse(
                    attachment.getId(),
                    attachment.getStorageKey(),
                    attachment.getFileName(),
                    attachment.getMimeType(),
                    attachment.getSizeBytes()))
        .collect(Collectors.toList());
  }

  private void validateAttachment(UUID senderId, SendMessageRequest request) {
    String key = request.storageKey().strip();
    if (!key.startsWith("users/" + senderId + "/") || key.length() > 300 || key.contains("..")) {
      throw new ForbiddenException("Attachment does not belong to the sender");
    }
    if (request.mimeType() == null || request.mimeType().isBlank()) {
      throw new BusinessRuleException("Attachment MIME type is required");
    }
    if (request.type() != null
        && "VOICE".equalsIgnoreCase(request.type())
        && !request.mimeType().toLowerCase(Locale.ROOT).startsWith("audio/")) {
      throw new BusinessRuleException("VOICE messages require an audio attachment");
    }
  }

  private List<MessageReactionResponse> mapReactions(UUID messageId) {
    Map<String, List<MessageReactionUserResponse>> grouped = new LinkedHashMap<>();
    List<MessageReaction> storedReactions = reactionRepository.findByMessageId(messageId);
    if (storedReactions == null) return List.of();
    for (MessageReaction reaction : storedReactions) {
      User user = findUser(reaction.getUserId());
      grouped
          .computeIfAbsent(reaction.getEmoji(), ignored -> new ArrayList<>())
          .add(
              new MessageReactionUserResponse(
                  reaction.getUserId(),
                  user == null ? null : user.getUsername(),
                  user == null ? null : user.getDisplayName()));
    }
    return grouped.entrySet().stream()
        .map(e -> new MessageReactionResponse(e.getKey(), e.getValue().size(), e.getValue()))
        .collect(Collectors.toList());
  }

  private User findUser(UUID userId) {
    return userRepository == null || userId == null
        ? null
        : userRepository.findById(userId).orElse(null);
  }
}

package com.example.chat_app_backend.user;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.UUID;

@Entity
@Table(name = "privacy_settings")
public class PrivacySettings {
  @Id
  @Column(name = "user_id", nullable = false)
  private UUID userId;

  @Column(name = "last_seen_visibility", nullable = false, length = 20)
  private String lastSeenVisibility = "EVERYONE";

  @Column(name = "online_status_visibility", nullable = false, length = 20)
  private String onlineStatusVisibility = "EVERYONE";

  @Column(name = "read_receipts_enabled", nullable = false)
  private boolean readReceiptsEnabled = true;

  @Column(name = "call_permission", nullable = false, length = 20)
  private String callPermission = "EVERYONE";

  @Column(name = "updated_at", nullable = false)
  private Instant updatedAt = Instant.now();

  public UUID getUserId() {
    return userId;
  }

  public void setUserId(UUID value) {
    userId = value;
  }

  public String getLastSeenVisibility() {
    return lastSeenVisibility;
  }

  public void setLastSeenVisibility(String value) {
    lastSeenVisibility = value;
  }

  public String getOnlineStatusVisibility() {
    return onlineStatusVisibility;
  }

  public void setOnlineStatusVisibility(String value) {
    onlineStatusVisibility = value;
  }

  public boolean isReadReceiptsEnabled() {
    return readReceiptsEnabled;
  }

  public void setReadReceiptsEnabled(boolean value) {
    readReceiptsEnabled = value;
  }

  public String getCallPermission() {
    return callPermission;
  }

  public void setCallPermission(String value) {
    callPermission = value;
  }

  public Instant getUpdatedAt() {
    return updatedAt;
  }

  public void setUpdatedAt(Instant value) {
    updatedAt = value;
  }
}

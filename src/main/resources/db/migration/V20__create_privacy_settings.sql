CREATE TABLE IF NOT EXISTS privacy_settings (
    user_id UUID PRIMARY KEY,
    last_seen_visibility VARCHAR(20) NOT NULL DEFAULT 'EVERYONE',
    online_status_visibility VARCHAR(20) NOT NULL DEFAULT 'EVERYONE',
    read_receipts_enabled BOOLEAN NOT NULL DEFAULT TRUE,
    call_permission VARCHAR(20) NOT NULL DEFAULT 'EVERYONE',
    updated_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    CONSTRAINT fk_privacy_settings_user FOREIGN KEY (user_id) REFERENCES users(id) ON DELETE CASCADE,
    CONSTRAINT chk_privacy_last_seen CHECK (last_seen_visibility IN ('EVERYONE', 'CONTACTS', 'NOBODY')),
    CONSTRAINT chk_privacy_online_status CHECK (online_status_visibility IN ('EVERYONE', 'CONTACTS', 'NOBODY')),
    CONSTRAINT chk_privacy_call_permission CHECK (call_permission IN ('EVERYONE', 'CONTACTS', 'NOBODY'))
);

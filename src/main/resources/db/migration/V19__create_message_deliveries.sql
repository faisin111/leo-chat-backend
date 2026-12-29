create table message_deliveries (
    message_id uuid not null references messages(id) on delete cascade,
    user_id uuid not null references users(id) on delete cascade,
    state varchar(12) not null default 'SENT',
    sent_at timestamp with time zone not null,
    delivered_at timestamp with time zone,
    read_at timestamp with time zone,
    primary key (message_id, user_id),
    constraint message_deliveries_state_check check (state in ('SENT', 'DELIVERED', 'READ'))
);

create index idx_message_deliveries_user_state on message_deliveries(user_id, state);

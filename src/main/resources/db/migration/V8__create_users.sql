-- Web app accounts. Usernames are stored lowercase, so the unique index is case-insensitive in effect.
create table users (
    id            text        primary key,
    username      text        not null unique,
    password_hash text        not null,
    created_at    timestamptz not null default now()
);

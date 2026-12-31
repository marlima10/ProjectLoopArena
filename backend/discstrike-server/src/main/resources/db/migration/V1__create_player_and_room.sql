-- Identifiers are UUIDs created by the application. Times are UTC (timestamptz).

create table player (
    id uuid primary key,
    oidc_issuer text not null,
    oidc_subject text not null,
    display_name varchar(32) not null,
    status text not null default 'ACTIVE',
    created_at timestamptz not null default now(),
    updated_at timestamptz not null default now(),
    constraint player_identity_key unique (oidc_issuer, oidc_subject),
    constraint player_display_name_check check (display_name = btrim(display_name) and display_name <> ''),
    constraint player_status_check check (status in ('ACTIVE', 'DISABLED'))
);

create table room (
    id uuid primary key,
    owner_player_id uuid not null,
    name varchar(60) not null,
    visibility text not null,
    mode text not null default 'SINGLE',
    status text not null default 'OPEN',
    invite_code_hash bytea,
    invite_expires_at timestamptz,
    version bigint not null default 0,
    created_at timestamptz not null default now(),
    constraint room_owner_fkey foreign key (owner_player_id) references player (id),
    constraint room_name_check check (name = btrim(name) and name <> ''),
    constraint room_visibility_check check (visibility in ('PUBLIC', 'PRIVATE')),
    constraint room_mode_check check (mode = 'SINGLE'),
    constraint room_status_check check (status in ('OPEN', 'IN_MATCH', 'CLOSED')),
    -- Only the SHA-256 of the invite is stored, always with an expiration date.
    constraint room_invite_check check (
        (invite_code_hash is null and invite_expires_at is null)
        or (visibility = 'PRIVATE' and invite_code_hash is not null and octet_length(invite_code_hash) = 32
            and invite_expires_at is not null)
    ),
    constraint room_version_check check (version >= 0)
);

create index room_lobby_idx on room (status, visibility, created_at);
create index room_owner_idx on room (owner_player_id);

create table room_member (
    room_id uuid not null,
    player_id uuid not null,
    seat smallint not null,
    ready boolean not null default false,
    joined_at timestamptz not null default now(),
    constraint room_member_pkey primary key (room_id, player_id),
    -- Two numbered seats: the database itself refuses a third player, even in concurrent requests.
    constraint room_member_seat_key unique (room_id, seat),
    constraint room_member_seat_check check (seat in (1, 2)),
    constraint room_member_room_fkey foreign key (room_id) references room (id),
    constraint room_member_player_fkey foreign key (player_id) references player (id)
);

create index room_member_player_idx on room_member (player_id);

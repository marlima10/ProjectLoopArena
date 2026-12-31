create table match (
    id uuid primary key,
    room_id uuid not null,
    status text not null,
    -- Rules and physics are frozen when the match starts.
    ruleset_version text not null,
    physics_version text not null,
    physics_config jsonb not null,
    starter_team text not null,
    current_team text not null,
    round_no smallint not null default 1,
    state_version bigint not null default 0,
    event_seq bigint not null default 0,
    deadline_at timestamptz,
    winner_team text,
    end_reason text,
    started_at timestamptz not null default now(),
    ended_at timestamptz,
    constraint match_room_fkey foreign key (room_id) references room (id),
    constraint match_status_check
        check (status in ('AIMING', 'SIMULATING', 'ROUND_INTERVAL', 'FINISHED', 'ABANDONED')),
    constraint match_physics_config_check check (jsonb_typeof(physics_config) = 'object'),
    constraint match_teams_check check (
        starter_team in ('RED', 'BLUE') and current_team in ('RED', 'BLUE') and winner_team in ('RED', 'BLUE')
    ),
    constraint match_round_no_check check (round_no between 1 and 5),
    constraint match_counters_check check (state_version >= 0 and event_seq >= 0),
    -- The clock runs only while someone has to act.
    constraint match_deadline_check check ((deadline_at is not null) = (status in ('AIMING', 'ROUND_INTERVAL'))),
    constraint match_ended_at_check check ((ended_at is not null) = (status in ('FINISHED', 'ABANDONED'))),
    -- DISCONNECTED without a winner means that both players left.
    constraint match_result_check check (
        case
            when status = 'FINISHED' then
                end_reason is not distinct from 'ROUNDS_WON' and winner_team is not null
            when status = 'ABANDONED' then
                coalesce(end_reason = 'RESIGNED' and winner_team is not null, false)
                or coalesce(end_reason = 'PHYSICS_FAILURE' and winner_team is null, false)
                or coalesce(end_reason = 'DISCONNECTED', false)
            else end_reason is null and winner_team is null
        end
    )
);

create index match_room_idx on match (room_id, started_at);
create index match_deadline_idx on match (status, deadline_at);
-- A room plays one match at a time.
create unique index match_active_room_key on match (room_id) where ended_at is null;

create table match_player (
    id uuid primary key,
    match_id uuid not null,
    player_id uuid not null,
    team text not null,
    member_order smallint not null default 1,
    role text not null default 'PLAYER',
    joined_at timestamptz not null default now(),
    constraint match_player_match_fkey foreign key (match_id) references match (id),
    constraint match_player_player_fkey foreign key (player_id) references player (id),
    constraint match_player_player_key unique (match_id, player_id),
    constraint match_player_order_key unique (match_id, team, member_order),
    -- Target of the shot foreign key, which also checks the team.
    constraint match_player_team_key unique (match_id, id, team),
    constraint match_player_team_check check (team in ('RED', 'BLUE')),
    constraint match_player_order_check check (member_order >= 1),
    constraint match_player_role_check check (role = 'PLAYER')
);

create index match_player_history_idx on match_player (player_id, match_id);

create table round (
    id uuid primary key,
    match_id uuid not null,
    number smallint not null,
    starter_team text not null,
    red_side text not null,
    status text not null default 'IN_PROGRESS',
    red_score smallint not null default 0,
    blue_score smallint not null default 0,
    winner_team text,
    regular_limit smallint not null default 8,
    extra_pairs smallint not null default 0,
    red_next_ready boolean not null default false,
    blue_next_ready boolean not null default false,
    started_at timestamptz not null default now(),
    ended_at timestamptz,
    constraint round_match_fkey foreign key (match_id) references match (id),
    constraint round_number_key unique (match_id, number),
    -- Target of the shot foreign key: a shot cannot point to a round of another match.
    constraint round_match_key unique (match_id, id),
    constraint round_number_check check (number between 1 and 5),
    constraint round_teams_check check (starter_team in ('RED', 'BLUE') and winner_team in ('RED', 'BLUE')),
    constraint round_red_side_check check (red_side in ('LEFT', 'RIGHT')),
    constraint round_status_check check (status in ('IN_PROGRESS', 'FINISHED', 'ABANDONED')),
    constraint round_counters_check
        check (red_score >= 0 and blue_score >= 0 and regular_limit >= 1 and extra_pairs >= 0),
    constraint round_result_check check (
        (winner_team is not null) = (status = 'FINISHED') and (ended_at is not null) = (status <> 'IN_PROGRESS')
    )
);

create table shot (
    id uuid primary key,
    match_id uuid not null,
    round_id uuid not null,
    match_player_id uuid not null,
    team text not null,
    team_attempt smallint not null,
    kind text not null,
    command_id uuid,
    body_hash bytea,
    request_state_version bigint,
    accepted_state_version bigint not null,
    x_mm numeric(7, 3),
    y_mm numeric(7, 3),
    angle_deg numeric(6, 3),
    power_pct numeric(6, 3),
    spin_deg_s numeric(7, 3),
    status text not null,
    result jsonb,
    accepted_at timestamptz not null default now(),
    settled_at timestamptz,
    constraint shot_round_fkey foreign key (match_id, round_id) references round (match_id, id),
    constraint shot_player_fkey
        foreign key (match_id, match_player_id, team) references match_player (match_id, id, team),
    -- The same command never creates a second shot.
    constraint shot_command_key unique (match_id, match_player_id, command_id),
    -- Two commands for the same turn compete for the same version; only one is accepted.
    constraint shot_state_version_key unique (match_id, accepted_state_version),
    -- Target of the checkpoint foreign key.
    constraint shot_match_key unique (match_id, id),
    constraint shot_attempt_check check (team_attempt >= 1),
    constraint shot_kind_check check (kind in ('LAUNCH', 'TIMEOUT')),
    constraint shot_status_check check (status in ('ACCEPTED', 'SETTLED', 'VOIDED', 'FAILED_RECOVERY')),
    constraint shot_versions_check check (accepted_state_version >= 0 and request_state_version >= 0),
    constraint shot_body_hash_check check (octet_length(body_hash) = 32),
    constraint shot_launch_fields_check check (
        case kind
            when 'LAUNCH' then
                num_nulls(command_id, body_hash, request_state_version, x_mm, y_mm, angle_deg, power_pct, spin_deg_s) = 0
            else
                num_nonnulls(command_id, body_hash, request_state_version, x_mm, y_mm, angle_deg, power_pct, spin_deg_s) = 0
        end
    ),
    -- Broad limits that also refuse NaN; the exact ones belong to the frozen ruleset.
    constraint shot_launch_range_check check (
        x_mm between 0 and 9999 and y_mm between 0 and 9999 and angle_deg between -90 and 90
        and power_pct between 0 and 100 and spin_deg_s between -9999 and 9999
    ),
    constraint shot_timeout_check check (kind <> 'TIMEOUT' or status = 'SETTLED'),
    constraint shot_settled_at_check check ((settled_at is not null) = (status in ('SETTLED', 'VOIDED'))),
    constraint shot_result_check check (
        (result is not null) = (kind = 'LAUNCH' and status = 'SETTLED')
        and (result is null or jsonb_typeof(result) = 'object')
    )
);

-- A voided shot gives the attempt back, so it does not count here.
create unique index shot_attempt_key on shot (round_id, team, team_attempt) where status <> 'VOIDED';
-- At most one shot is being simulated per match; recovery also finds it here.
create unique index shot_pending_key on shot (match_id) where status = 'ACCEPTED';
create index shot_history_idx on shot (match_id, accepted_at);

create table match_checkpoint (
    id uuid primary key,
    match_id uuid not null,
    state_version bigint not null,
    last_event_seq bigint not null,
    last_settled_shot_id uuid,
    state jsonb not null,
    created_at timestamptz not null default now(),
    constraint match_checkpoint_match_fkey foreign key (match_id) references match (id),
    constraint match_checkpoint_shot_fkey
        foreign key (match_id, last_settled_shot_id) references shot (match_id, id),
    -- Also serves the search for the latest checkpoint, read backwards.
    constraint match_checkpoint_version_key unique (match_id, state_version),
    constraint match_checkpoint_counters_check check (state_version >= 0 and last_event_seq >= 0),
    constraint match_checkpoint_state_check check (jsonb_typeof(state) = 'object')
);

create table match_event (
    id uuid primary key,
    match_id uuid not null,
    event_seq bigint not null,
    state_version bigint not null,
    event_type text not null,
    schema_version smallint not null default 1,
    payload jsonb not null,
    occurred_at timestamptz not null default now(),
    constraint match_event_match_fkey foreign key (match_id) references match (id),
    constraint match_event_seq_key unique (match_id, event_seq),
    constraint match_event_counters_check check (event_seq >= 1 and state_version >= 0 and schema_version >= 1),
    -- Durable events of docs/WEBSOCKET.md; a new type needs a new migration.
    constraint match_event_type_check check (event_type in (
        'MATCH_STARTED', 'TURN_STARTED', 'SHOT_STARTED', 'SHOT_SETTLED', 'SHOT_VOIDED', 'TURN_EXPIRED',
        'TIE_BREAK_STARTED', 'ROUND_FINISHED', 'ROUND_READY_CHANGED', 'ROUND_STARTED', 'MATCH_FINISHED'
    )),
    constraint match_event_payload_check check (jsonb_typeof(payload) = 'object')
);

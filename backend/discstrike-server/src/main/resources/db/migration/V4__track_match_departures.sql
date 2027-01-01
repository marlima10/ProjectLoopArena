-- Facts that may end a match outside the table. They are kept here, and not in memory, because a departure during a
-- simulation is only applied after the shot is settled.
alter table match_player
    add column resigned_at timestamptz,
    -- Present while the player is away; the tolerance counts from it.
    add column disconnected_at timestamptz;

-- The end of a match now reopens its room. Rooms whose match ended before this change are reopened here.
update room_member set ready = false
where room_id in (
    select r.id from room r
    where r.status = 'IN_MATCH' and not exists (select 1 from match m where m.room_id = r.id and m.ended_at is null)
);
update room r set status = 'OPEN', version = version + 1
where r.status = 'IN_MATCH' and not exists (select 1 from match m where m.room_id = r.id and m.ended_at is null);

-- A player stays in one room at a time, even in concurrent requests. Closing a room removes its members.
drop index room_member_player_idx;
create unique index room_member_player_key on room_member (player_id);

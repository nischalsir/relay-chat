-- Relay v96: opening a channel brings it back into the chat list.
-- "Delete chat" only hides a channel for that person; they are still in it. Until now only a new post brought it back,
-- so someone who opened it before that (the account switcher, the Channels page) got an empty chat without a name.
create or replace function private.follow_channel(channel uuid) returns void
language plpgsql security definer set search_path = '' as $$
declare
  uid uuid := private.require_user();
begin
  if not private.is_channel(channel) then raise exception 'not_found'; end if;
  -- Already in, only hidden: free, and before the hold check so an owner can still reach "Keep channel".
  update private.conversation_members m set removed = false
    where m.conversation_id = channel and m.user_id = uid and m.left_seq is null and not m.declined and m.removed;
  if found then
    perform realtime.send(jsonb_build_object('conversation_id', channel, 'change_seq', 0), 'message', 'user:' || uid, true);
    return;
  end if;
  if private.channel_held(channel) then raise exception 'channel_deleted'; end if;
  if private.is_active_member(channel, uid) then return; end if;
  if private.join_price(channel, uid) > 0 then raise exception 'stars_needed'; end if;
  perform private.check_rate(uid, 'follow_channel', 60, interval '1 hour');
  if (select count(*) from private.conversation_members m where m.conversation_id = channel and m.left_seq is null)
      >= private.channel_max() then
    raise exception 'channel_full';
  end if;
  insert into private.conversation_members (conversation_id, user_id, accepted, admin) values (channel, uid, true, false)
    on conflict (conversation_id, user_id) do update set left_seq = null, removed = false, declined = false, accepted = true, admin = false;
  perform realtime.send(jsonb_build_object('conversation_id', channel, 'change_seq', 0), 'message', 'user:' || uid, true);
end $$;

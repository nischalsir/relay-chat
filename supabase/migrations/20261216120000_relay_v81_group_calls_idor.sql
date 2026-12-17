-- Relay v81: fix group call IDOR and Realtime hint spam in leave_group_call, decline_group_call, and group_call_alive.
--
-- Fixes Critical #3:
-- 1. leave_group_call, decline_group_call, and group_call_alive previously did not check group membership or UPDATE
--    row presence, allowing any authenticated non-member with a call_id UUID to read the full group_call_card and
--    broadcast Realtime 'call' hints to real participants.
-- 2. All three RPCs now lock the group_calls row, verify active non-story group membership (raising 'not_found' to
--    avoid a call_id existence oracle and cleanly terminate evicted clients), and only emit Realtime hints / stop-ring
--    actions when a participant row actually changed state.

create or replace function private.leave_group_call(call uuid)
returns jsonb language plpgsql security definer set search_path = '' as $$
declare
  uid uuid := private.require_user();
  g private.group_calls;
  changed boolean;
begin
  select * into g from private.group_calls x where x.id = call for update;
  if g.id is null or not exists (
    select 1
    from private.conversations c
    join private.conversation_members m on m.conversation_id = c.id
    where c.id = g.conversation_id
      and c.type = 'group'
      and c.close_story_of is null
      and m.user_id = uid
      and m.left_seq is null
      and not m.declined
      and not m.removed
  ) then
    raise exception 'not_found';
  end if;

  update private.group_call_people p set state = 'left', left_at = now()
    where p.call_id = call and p.user_id = uid and p.state = 'joined';
  changed := found;

  if changed then
    delete from private.group_call_signals s
      where s.call_id = call and (s.recipient_id = uid or s.sender_id = uid);
    perform private.group_call_tidy(call);
    perform private.group_call_hint(call);
  end if;

  return private.group_call_card(call, uid);
end $$;

create or replace function private.decline_group_call(call uuid)
returns jsonb language plpgsql security definer set search_path = '' as $$
declare
  uid uuid := private.require_user();
  g private.group_calls;
  changed boolean;
begin
  select * into g from private.group_calls x where x.id = call for update;
  if g.id is null or not exists (
    select 1
    from private.conversations c
    join private.conversation_members m on m.conversation_id = c.id
    where c.id = g.conversation_id
      and c.type = 'group'
      and c.close_story_of is null
      and m.user_id = uid
      and m.left_seq is null
      and not m.declined
      and not m.removed
  ) then
    raise exception 'not_found';
  end if;

  update private.group_call_people p set state = 'declined'
    where p.call_id = call and p.user_id = uid and p.state = 'ringing';
  changed := found;

  if changed then
    perform private.group_call_stop_ring(call, uid, false);
    perform private.group_call_hint(call);
  end if;

  return private.group_call_card(call, uid);
end $$;

create or replace function private.group_call_alive(call uuid)
returns jsonb language plpgsql security definer set search_path = '' as $$
declare
  uid uuid := private.require_user();
  g private.group_calls;
begin
  select * into g from private.group_calls x where x.id = call for update;
  if g.id is null or not exists (
    select 1
    from private.conversations c
    join private.conversation_members m on m.conversation_id = c.id
    where c.id = g.conversation_id
      and c.type = 'group'
      and c.close_story_of is null
      and m.user_id = uid
      and m.left_seq is null
      and not m.declined
      and not m.removed
  ) then
    raise exception 'not_found';
  end if;

  update private.group_call_people p set seen_at = now()
    where p.call_id = call and p.user_id = uid and p.state = 'joined';
  perform private.group_call_tidy(call);
  return private.group_call_card(call, uid);
end $$;

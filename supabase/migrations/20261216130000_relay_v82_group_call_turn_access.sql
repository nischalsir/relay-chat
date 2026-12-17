-- Relay v82: allow active group call participants to obtain TURN relay credentials from ice-servers.
--
-- Fixes Critical #4:
-- ice-servers previously checked only get_live_call() (1:1 private.calls), returning 403 not_allowed for every
-- group call and forcing WebRTC group mesh connections to fall back to STUN-only.

create or replace function private.has_live_call() returns boolean
language plpgsql stable security definer set search_path = '' as $$
declare
  uid uuid := private.require_user();
begin
  if (private.live_call_of(uid)).id is not null then
    return true;
  end if;
  return exists (
    select 1
    from private.group_calls g
    join private.conversations c on c.id = g.conversation_id
    join private.conversation_members m
      on m.conversation_id = g.conversation_id and m.user_id = uid
    join private.group_call_people p
      on p.call_id = g.id and p.user_id = uid
    where g.ended_at is null
      and c.type = 'group'
      and c.close_story_of is null
      and m.left_seq is null
      and not m.declined
      and not m.removed
      and (
        (p.state = 'joined' and p.seen_at >= now() - private.group_call_stale())
        or (p.state = 'ringing' and p.rang_at >= now() - private.group_call_ring())
      )
  );
end $$;

create or replace function public.has_live_call() returns boolean
language sql security invoker set search_path = '' as $$ select private.has_live_call() $$;

revoke all on function private.has_live_call(), public.has_live_call() from public, anon, authenticated;
grant execute on function private.has_live_call(), public.has_live_call() to authenticated;

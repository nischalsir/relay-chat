-- Verified perk "Story replays": counts how many extra times each friend watched a story.
-- The first view is the read receipt as before; every later open adds one replay here.

create table if not exists private.story_replays (
  message_id uuid not null references private.messages (id) on delete cascade,
  viewer_id uuid not null,
  replays integer not null default 1 check (replays >= 1),
  last_at timestamptz not null default now(),
  primary key (message_id, viewer_id)
);
alter table private.story_replays enable row level security;

-- A friend opened a story they had already seen.
create or replace function private.story_replay(message uuid)
 returns void
 language plpgsql
 security definer
 set search_path to ''
as $function$
declare
  uid uuid := private.require_user();
  m private.messages := private.require_message(message, uid);
begin
  if m.sender_id = uid or m.deleted_at is not null then return; end if;
  if not exists (
    select 1 from private.conversations c
    where c.id = m.conversation_id and (c.story_of is not null or c.close_story_of is not null)
  ) then raise exception 'not_allowed'; end if;
  insert into private.story_replays as r (message_id, viewer_id)
    values (message, uid)
    on conflict (message_id, viewer_id) do update
      set replays = least(r.replays + 1, 999), last_at = now()
      -- One count per minute, so flicking back and forth doesn't inflate it.
      where r.last_at < now() - interval '1 minute';
end $function$;

-- Replays on one of my stories. Only the story's owner, and only while Verified.
create or replace function private.story_replays_of(message uuid)
 returns table (user_id uuid, replays integer)
 language plpgsql
 stable
 security definer
 set search_path to ''
as $function$
declare
  uid uuid := private.require_user();
  m private.messages := private.require_message(message, uid);
begin
  if m.sender_id is distinct from uid then raise exception 'not_allowed'; end if;
  if not private.is_verified_active(uid) then raise exception 'verified_required'; end if;
  return query select r.viewer_id, r.replays from private.story_replays r where r.message_id = message;
end $function$;

create or replace function public.relay_story_replay(p_message uuid)
 returns void
 language sql
 set search_path to ''
as $function$
  select private.story_replay(p_message)
$function$;

create or replace function public.relay_story_replays(p_message uuid)
 returns table (user_id uuid, replays integer)
 language sql
 set search_path to ''
as $function$
  select * from private.story_replays_of(p_message)
$function$;

revoke all on function private.story_replay(uuid) from public, anon;
revoke all on function private.story_replays_of(uuid) from public, anon;
revoke all on function public.relay_story_replay(uuid) from public, anon;
revoke all on function public.relay_story_replays(uuid) from public, anon;
grant execute on function private.story_replay(uuid) to authenticated;
grant execute on function private.story_replays_of(uuid) to authenticated;
grant execute on function public.relay_story_replay(uuid) to authenticated;
grant execute on function public.relay_story_replays(uuid) to authenticated;

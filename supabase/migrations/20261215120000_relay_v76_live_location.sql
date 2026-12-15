-- Relay v76: live location, and a fix for v75's phone registration.

-- 1. v75 took the private e2e_register away from signed-in users, but its public wrapper runs as them: a phone setting up
--    encryption would be refused. Same grants as every other private function behind a public wrapper.
grant execute on function private.e2e_register(int, text, int, text, text, int, text, text, text) to authenticated;

-- 2. Live location ------------------------------------------------------------------------------------------------------
-- The location message (end-to-end encrypted) carries when sharing ends and a key made for it on the sender's phone.
-- Each new position is sealed with that key on the phone, so this table only ever holds text the server cannot read:
-- one row per shared location, overwritten as the sender moves.
create table if not exists private.live_locations (
  message_id uuid primary key references private.messages (id) on delete cascade,
  conversation_id uuid not null references private.conversations (id) on delete cascade,
  sender_id uuid not null,
  body text check (body is null or char_length(body) <= 4000),
  ends_at timestamptz not null,
  stopped_at timestamptz,
  updated_at timestamptz not null default now()
);
create index if not exists live_locations_conversation on private.live_locations (conversation_id, ends_at);
alter table private.live_locations enable row level security;

create or replace function private.live_start(message uuid, ends_at timestamptz) returns void
language plpgsql security definer set search_path = '' as $$
declare
  uid uuid := private.require_user();
  m private.messages := private.require_message(message, uid);
begin
  if m.sender_id is distinct from uid or m.deleted_at is not null or m.type not in ('encrypted', 'location') then
    raise exception 'not_allowed';
  end if;
  if live_start.ends_at <= now() or live_start.ends_at > now() + interval '8 hours 5 minutes' then raise exception 'invalid_input'; end if;
  perform private.check_can_reach(m.conversation_id, uid);
  perform private.check_rate(uid, 'live_start', 60, interval '1 day');
  delete from private.live_locations l where l.ends_at < now() - interval '7 days';
  insert into private.live_locations (message_id, conversation_id, sender_id, ends_at)
    values (message, m.conversation_id, uid, live_start.ends_at)
    on conflict (message_id) do nothing;
end $$;

create or replace function private.live_move(message uuid, sealed text) returns void
language plpgsql security definer set search_path = '' as $$
declare
  uid uuid := private.require_user();
  l private.live_locations;
begin
  if sealed is null or char_length(sealed) not between 1 and 4000 then raise exception 'invalid_input'; end if;
  select x.* into l from private.live_locations x where x.message_id = message and x.sender_id = uid for update;
  if not found or l.stopped_at is not null or l.ends_at <= now() then raise exception 'ended'; end if;
  -- At most one move every few seconds; a faster one is simply skipped.
  if l.body is not null and l.updated_at > now() - interval '4 seconds' then return; end if;
  update private.live_locations x set body = sealed, updated_at = now() where x.message_id = message;
  perform private.hint(l.conversation_id, 'live', 0);
end $$;

create or replace function private.live_stop(message uuid) returns void
language plpgsql security definer set search_path = '' as $$
declare
  uid uuid := private.require_user();
  conversation uuid;
begin
  update private.live_locations x set stopped_at = now(), updated_at = now()
    where x.message_id = message and x.sender_id = uid and x.stopped_at is null and x.ends_at > now()
    returning x.conversation_id into conversation;
  if conversation is not null then perform private.hint(conversation, 'live', 0); end if;
end $$;

-- Every live location in a chat, for its members still in it.
create or replace function private.live_positions(conversation uuid) returns table (
  message_id uuid, sender_id uuid, body text, ends_at timestamptz, stopped_at timestamptz, updated_at timestamptz)
language plpgsql stable security definer set search_path = '' as $$
declare
  uid uuid := private.require_user();
begin
  if not exists (select 1 from private.conversation_members c
      where c.conversation_id = conversation and c.user_id = uid and c.left_seq is null) then
    return;
  end if;
  return query select l.message_id, l.sender_id, l.body, l.ends_at, l.stopped_at, l.updated_at
    from private.live_locations l join private.messages m on m.id = l.message_id
    where l.conversation_id = conversation and m.deleted_at is null and l.ends_at > now() - interval '7 days'
    order by l.updated_at desc limit 50;
end $$;

create or replace function public.live_start(message uuid, ends_at timestamptz) returns void
language sql set search_path = '' as $$ select private.live_start($1, $2) $$;
create or replace function public.live_move(message uuid, sealed text) returns void
language sql set search_path = '' as $$ select private.live_move($1, $2) $$;
create or replace function public.live_stop(message uuid) returns void
language sql set search_path = '' as $$ select private.live_stop($1) $$;
create or replace function public.live_positions(conversation uuid) returns table (
  message_id uuid, sender_id uuid, body text, ends_at timestamptz, stopped_at timestamptz, updated_at timestamptz)
language sql stable set search_path = '' as $$ select * from private.live_positions($1) $$;

revoke all on function private.live_start(uuid, timestamptz), private.live_move(uuid, text), private.live_stop(uuid),
  private.live_positions(uuid) from public, anon;
grant execute on function private.live_start(uuid, timestamptz), private.live_move(uuid, text), private.live_stop(uuid),
  private.live_positions(uuid) to authenticated;
revoke all on function public.live_start(uuid, timestamptz), public.live_move(uuid, text), public.live_stop(uuid),
  public.live_positions(uuid) from public, anon;
grant execute on function public.live_start(uuid, timestamptz), public.live_move(uuid, text), public.live_stop(uuid),
  public.live_positions(uuid) to authenticated;

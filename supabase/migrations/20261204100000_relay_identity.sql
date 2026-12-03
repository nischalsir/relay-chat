-- Relay: the app's own account (see RELAY_PLATFORM.md). A real user row that can never sign in, friends with
-- everyone, with an ordinary direct chat per person. Relay has no encryption keys, so its chat is plain on purpose
-- (the app says so), and only database functions write as Relay. Every other chat stays end-to-end encrypted.

create function private.relay_id() returns uuid language sql immutable set search_path = '' as $$
  select '7e1a7000-0000-4000-8000-000000000001'::uuid
$$;

-- Badges only the server sets. Users can't write profiles directly; these are left out of every user-facing update.
alter table public.profiles add column official boolean not null default false;
alter table public.profiles add column verified_at timestamptz;

-- Relay's messages: a JSON payload in media (what kind, title, card), and plain words in text for old app versions,
-- which show a message type they don't know as text.
alter table private.messages drop constraint messages_type_check;
alter table private.messages add constraint messages_type_check
  check (type in ('text', 'image', 'video', 'file', 'voice', 'call', 'notice', 'location', 'gif', 'encrypted', 'relay'));
-- Only Relay writes them.
alter table private.messages add constraint relay_from_relay
  check (type <> 'relay' or sender_id = '7e1a7000-0000-4000-8000-000000000001'::uuid);

-- One per person: how Relay answers them, and whether a person needs to look.
create table private.relay_threads (
  user_id uuid primary key references auth.users (id) on delete cascade,
  conversation_id uuid not null unique references private.conversations (id) on delete cascade,
  mode text not null default 'auto' check (mode in ('auto', 'admin')),
  needs_admin boolean not null default false,
  assigned_to uuid references auth.users (id) on delete set null,
  last_user_message_at timestamptz,
  resolved_at timestamptz,
  welcomed_at timestamptz,
  created_at timestamptz not null default now()
);
create index relay_threads_waiting on private.relay_threads (needs_admin, last_user_message_at desc);
alter table private.relay_threads enable row level security;

-- The account ------------------------------------------------------------------------------------
-- No password, no way in: banned for ever. Inserting here runs handle_new_user, which makes the profile.
insert into auth.users (instance_id, id, aud, role, email, encrypted_password, email_confirmed_at, banned_until,
    raw_app_meta_data, raw_user_meta_data, created_at, updated_at, is_sso_user, is_anonymous)
  values ('00000000-0000-0000-0000-000000000000', private.relay_id(), 'authenticated', 'authenticated',
    'relay@system.invalid', '', now(), 'infinity', '{"provider":"system","providers":[]}', '{}', now(), now(), false, false)
  on conflict (id) do nothing;
update public.profiles set username = 'relay', display_name = 'Relay', official = true,
    bio = 'The official Relay account: updates, help and verification.'
  where id = private.relay_id();

-- Writing as Relay ------------------------------------------------------------------------------
create function private.relay_chat(uid uuid) returns uuid
language plpgsql security definer set search_path = '' as $$
declare
  relay uuid := private.relay_id();
  key text := least(uid, relay)::text || ':' || greatest(uid, relay)::text;
  chat uuid;
begin
  if uid is null or uid = relay then raise exception 'invalid_user'; end if;
  insert into private.friends (a, b) values (least(uid, relay), greatest(uid, relay)) on conflict do nothing;
  select c.id into chat from private.conversations c where c.direct_key = key;
  if chat is null then
    insert into private.conversations (direct_key, created_by) values (key, relay)
      on conflict (direct_key) do nothing returning id into chat;
    if chat is null then
      select c.id into chat from private.conversations c where c.direct_key = key;
    end if;
  end if;
  insert into private.conversation_members (conversation_id, user_id, accepted)
    values (chat, uid, true), (chat, relay, true) on conflict do nothing;
  insert into private.relay_threads (user_id, conversation_id) values (uid, chat) on conflict do nothing;
  return chat;
end $$;

-- A message from Relay to one person. [payload] says what it is ("k": auto, admin, announcement, system,
-- verification); [words] is what older apps and notifications show.
create function private.relay_say(uid uuid, words text, payload jsonb) returns uuid
language plpgsql security definer set search_path = '' as $$
declare
  chat uuid := private.relay_chat(uid);
  change bigint;
  msg uuid := gen_random_uuid();
  at timestamptz;
begin
  if payload is null or payload ->> 'k' is null then raise exception 'invalid_message'; end if;
  -- Someone who deleted the chat gets it back with the new message.
  update private.conversation_members m set removed = false where m.conversation_id = chat and m.user_id = uid and m.removed;
  change := private.next_change(chat);
  insert into private.messages (id, conversation_id, seq, change_seq, sender_id, type, text, media)
    values (msg, chat, change, change, private.relay_id(), 'relay', left(words, 4000), payload)
    returning sent_at into at;
  update private.conversations c set last_message_at = at where c.id = chat;
  perform private.hint(chat, 'message', change);
  return msg;
end $$;

create function private.relay_welcome(uid uuid) returns void
language plpgsql security definer set search_path = '' as $$
begin
  perform private.relay_chat(uid);
  update private.relay_threads t set welcomed_at = now() where t.user_id = uid and t.welcomed_at is null;
  if not found then return; end if;
  perform private.relay_say(uid,
    E'Welcome to Relay! \U0001F44B\nThis is the official Relay account. Here you get app updates and announcements, answers to questions, and account verification.\nAsk me anything, or type "help".',
    jsonb_build_object('k', 'system', 'card', 'welcome'));
end $$;

-- New people get Relay straight away.
create or replace function private.handle_new_user() returns trigger
language plpgsql security definer set search_path = '' as $$
begin
  insert into public.profiles (id) values (new.id);
  insert into public.user_settings (user_id) values (new.id);
  if new.id <> private.relay_id() then perform private.relay_welcome(new.id); end if;
  return new;
end $$;

-- Everyone here already.
select private.relay_welcome(u.id) from auth.users u where u.id <> private.relay_id();

-- Protection ---------------------------------------------------------------------------------------
-- Relay can't be unfriended or blocked (mute the chat instead).
create or replace function private.remove_friend(target uuid) returns void
language plpgsql security definer set search_path = '' as $$
declare
  uid uuid := private.require_user();
begin
  if target = private.relay_id() then raise exception 'relay_stays'; end if;
  delete from private.friends f where f.a = least(uid, target) and f.b = greatest(uid, target);
  if found then perform private.tell_friends(uid, target); end if;
end $$;

create or replace function private.block_user(target uuid) returns void
language plpgsql security definer set search_path = '' as $$
declare
  uid uuid := private.require_user();
begin
  if target is null or target = uid then raise exception 'invalid_user'; end if;
  if target = private.relay_id() then raise exception 'relay_stays'; end if;
  if not exists (select 1 from public.profiles p where p.id = target) then raise exception 'not_found'; end if;
  insert into public.blocks (blocker_id, blocked_id) values (uid, target) on conflict do nothing;
end $$;

-- No calls to Relay, and nothing but words in its chat (receipts go through their own upload), never encrypted and
-- never disappearing: Relay has to read what it's sent, and its messages stay.
create function private.relay_guard() returns trigger
language plpgsql security definer set search_path = '' as $$
begin
  if new.type <> 'text' and new.sender_id is distinct from private.relay_id() then
    if exists (select 1 from private.relay_threads t where t.conversation_id = new.conversation_id) then
      raise exception 'relay_text_only';
    end if;
  end if;
  return new;
end $$;
create trigger relay_guard before insert on private.messages for each row execute function private.relay_guard();

create function private.relay_no_calls() returns trigger
language plpgsql security definer set search_path = '' as $$
begin
  if private.relay_id() in (new.caller_id, new.callee_id) then raise exception 'relay_no_calls'; end if;
  return new;
end $$;
create trigger relay_no_calls before insert on private.calls for each row execute function private.relay_no_calls();

create function private.relay_no_timer() returns trigger
language plpgsql security definer set search_path = '' as $$
begin
  if new.disappear_seconds is distinct from old.disappear_seconds then
    if exists (select 1 from private.relay_threads t where t.conversation_id = new.id) then
      raise exception 'relay_no_timer';
    end if;
  end if;
  return new;
end $$;
create trigger relay_no_timer before update on private.conversations for each row execute function private.relay_no_timer();

-- Relay posts no story and sees none.
create or replace function private.stories_follow_friends() returns trigger
language plpgsql security definer set search_path = '' as $$
begin
  if private.relay_id() in (coalesce(new.a, old.a), coalesce(new.b, old.b)) then return null; end if;
  if tg_op = 'INSERT' then
    insert into private.conversation_members (conversation_id, user_id, accepted)
      select c.id, case when c.story_of = new.a then new.b else new.a end, true
      from private.conversations c where c.story_of in (new.a, new.b)
      on conflict do nothing;
    return null;
  end if;
  delete from private.conversation_members m using private.conversations c
    where m.conversation_id = c.id
      and ((c.story_of = old.a and m.user_id = old.b) or (c.story_of = old.b and m.user_id = old.a));
  return null;
end $$;

create or replace function private.my_story() returns uuid
language plpgsql security definer set search_path = '' as $$
declare
  uid uuid := private.require_user();
  story uuid;
begin
  select c.id into story from private.conversations c where c.story_of = uid;
  if story is not null then return story; end if;
  insert into private.conversations (type, story_of, disappear_seconds) values ('story', uid, 86400)
    on conflict (story_of) do nothing returning id into story;
  if story is null then return (select c.id from private.conversations c where c.story_of = uid); end if;
  insert into private.conversation_members (conversation_id, user_id, accepted, admin) values (story, uid, true, true);
  insert into private.conversation_members (conversation_id, user_id, accepted)
    select story, case when f.a = uid then f.b else f.a end, true from private.friends f
    where (f.a = uid or f.b = uid) and private.relay_id() not in (f.a, f.b)
    on conflict do nothing;
  return story;
end $$;
delete from private.conversation_members m using private.conversations c
  where m.conversation_id = c.id and c.type = 'story' and m.user_id = private.relay_id();

-- Nobody else can pass for Relay: not as a username, and not as a name that reads as "relay".
-- Letters only, after folding digits, symbols and Cyrillic look-alikes into Latin ones ("Re1ay", "R e l a y", "ReIay").
create function private.looks_official(name text) returns boolean
language sql immutable set search_path = '' as $$
  select regexp_replace(translate(lower(coalesce(name, '')), '013457@$|!аеорсухіІ', 'oleastasllaeopcyxii'), '[^a-z]', '', 'g')
    ~ '^(the|official)?re[il]ay(official|team|support|admin|app|help|staff|bot|verify|verification|hq|news|updates)?$'
$$;

create function private.reserved_username(name text) returns boolean
language sql immutable set search_path = '' as $$
  select private.looks_official(name)
    or regexp_replace(lower(coalesce(name, '')), '[^a-z]', '', 'g')
      in ('admin', 'administrator', 'official', 'support', 'moderator', 'mod', 'system', 'staff', 'help', 'verify',
          'verification', 'security', 'team', 'root')
$$;

create function private.relay_names() returns trigger
language plpgsql security definer set search_path = '' as $$
begin
  if new.id = private.relay_id() then return new; end if;
  -- The badge columns never change through an ordinary profile update.
  if tg_op = 'UPDATE' and (new.official is distinct from old.official) and current_setting('relay.badge', true) is distinct from 'on' then
    raise exception 'not_allowed';
  end if;
  if new.official and current_setting('relay.badge', true) is distinct from 'on' then raise exception 'not_allowed'; end if;
  if tg_op = 'UPDATE' and new.verified_at is distinct from old.verified_at and current_setting('relay.badge', true) is distinct from 'on' then
    raise exception 'not_allowed';
  end if;
  if new.username is distinct from (case when tg_op = 'UPDATE' then old.username end)
      and private.reserved_username(new.username) then
    raise exception 'username_taken';
  end if;
  if new.display_name is distinct from (case when tg_op = 'UPDATE' then old.display_name end)
      and private.looks_official(new.display_name) then
    raise exception 'invalid_display_name';
  end if;
  return new;
end $$;
create trigger relay_names before insert or update on public.profiles for each row execute function private.relay_names();

-- Badges for the app to draw: Relay's official one and verified accounts. Badges are public, like names.
create type public.badge_card as (user_id uuid, official boolean, verified boolean);
create function private.get_badges(ids uuid[]) returns setof public.badge_card
language plpgsql stable security definer set search_path = '' as $$
declare
  uid uuid := private.require_user();
begin
  if cardinality(ids) > 500 then raise exception 'too_many'; end if;
  return query
    select p.id, p.official, p.verified_at is not null from public.profiles p
    where p.id = any (ids) and (p.official or p.verified_at is not null);
end $$;

create function private.relay_info() returns jsonb
language plpgsql stable security definer set search_path = '' as $$
declare
  uid uuid := private.require_user();
begin
  return jsonb_build_object('relay', private.relay_id(),
    'conversation', (select t.conversation_id from private.relay_threads t where t.user_id = uid),
    'verified', (select p.verified_at is not null from public.profiles p where p.id = uid));
end $$;

create function public.get_badges(ids uuid[]) returns setof public.badge_card
language sql stable security invoker set search_path = '' as $$ select * from private.get_badges(ids) $$;
create function public.relay_info() returns jsonb
language sql stable security invoker set search_path = '' as $$ select private.relay_info() $$;

revoke execute on function
  private.relay_id(), private.relay_chat(uuid), private.relay_say(uuid, text, jsonb), private.relay_welcome(uuid),
  private.relay_guard(), private.relay_no_calls(), private.relay_no_timer(), private.looks_official(text),
  private.reserved_username(text), private.relay_names(), private.get_badges(uuid[]), private.relay_info(),
  public.get_badges(uuid[]), public.relay_info()
from public, anon;
grant execute on function private.get_badges(uuid[]), private.relay_info(), public.get_badges(uuid[]), public.relay_info()
  to authenticated;

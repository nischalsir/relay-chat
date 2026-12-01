-- Conversations and messages.
-- Tables live in the private schema. The app reads and writes only through functions, and realtime carries
-- hints (IDs and counters), never message text.

-- Tables -------------------------------------------------------------------------------------------
create table private.conversations (
  id uuid primary key default gen_random_uuid(),
  type text not null default 'direct' check (type in ('direct', 'group')),
  direct_key text unique,
  created_by uuid references auth.users (id) on delete set null,
  created_at timestamptz not null default now(),
  -- Raised under a row lock by every change, so message order matches commit order.
  change_counter bigint not null default 0,
  last_message_at timestamptz,
  check ((type = 'direct') = (direct_key is not null))
);
create index conversations_created_by on private.conversations (created_by);

create table private.conversation_members (
  conversation_id uuid not null references private.conversations (id) on delete cascade,
  user_id uuid not null references auth.users (id) on delete cascade,
  joined_at timestamptz not null default now(),
  last_delivered_seq bigint not null default 0,
  last_read_seq bigint not null default 0,
  -- What others are told; stands still while read receipts are off.
  shared_read_seq bigint not null default 0,
  pinned boolean not null default false,
  archived boolean not null default false,
  muted_until timestamptz,
  primary key (conversation_id, user_id)
);
create index conversation_members_user on private.conversation_members (user_id, conversation_id);

create table private.messages (
  id uuid primary key,
  conversation_id uuid not null references private.conversations (id) on delete cascade,
  seq bigint not null,
  change_seq bigint not null,
  sender_id uuid references auth.users (id) on delete set null,
  type text not null default 'text' check (type in ('text')),
  text text check (char_length(text) <= 4000),
  reply_to_id uuid references private.messages (id) on delete set null,
  forwarded boolean not null default false,
  sent_at timestamptz not null default clock_timestamp(),
  edited_at timestamptz,
  deleted_at timestamptz,
  unique (conversation_id, seq),
  check (deleted_at is null or text is null)
);
create index messages_changes on private.messages (conversation_id, change_seq);
create index messages_sender on private.messages (sender_id, sent_at);
create index messages_reply on private.messages (reply_to_id);

create table private.message_reactions (
  message_id uuid not null references private.messages (id) on delete cascade,
  user_id uuid not null references auth.users (id) on delete cascade,
  emoji text not null check (char_length(emoji) between 1 and 32),
  at timestamptz not null default clock_timestamp(),
  primary key (message_id, user_id)
);
create index message_reactions_user on private.message_reactions (user_id);

create table private.hidden_messages (
  user_id uuid not null references auth.users (id) on delete cascade,
  message_id uuid not null references private.messages (id) on delete cascade,
  primary key (user_id, message_id)
);
create index hidden_messages_message on private.hidden_messages (message_id);

create table private.last_seen (
  user_id uuid primary key references auth.users (id) on delete cascade,
  at timestamptz not null
);

alter table private.conversations enable row level security;
alter table private.conversation_members enable row level security;
alter table private.messages enable row level security;
alter table private.message_reactions enable row level security;
alter table private.hidden_messages enable row level security;
alter table private.last_seen enable row level security;

-- Shapes the app receives --------------------------------------------------------------------------
create type public.message_card as (
  id uuid, conversation_id uuid, seq bigint, change_seq bigint, sender_id uuid, type text, text text,
  reply_to_id uuid, reply_sender_id uuid, reply_type text, reply_text text,
  forwarded boolean, reactions jsonb, sent_at timestamptz, edited_at timestamptz, deleted_at timestamptz, hidden boolean
);

create type public.inbox_card as (
  conversation_id uuid, type text, change_counter bigint,
  other_user_id uuid, other_username text, other_display_name text, other_avatar_path text,
  other_delivered_seq bigint, other_read_seq bigint,
  last_message jsonb, unread_count int, pinned boolean, archived boolean, muted_until timestamptz
);

-- Helpers ------------------------------------------------------------------------------------------
create function private.is_member(conversation uuid, uid uuid) returns boolean
language sql stable security definer set search_path = '' as $$
  select exists (
    select 1 from private.conversation_members m where m.conversation_id = conversation and m.user_id = uid)
$$;

create function private.shares_conversation(a uuid, b uuid) returns boolean
language sql stable security definer set search_path = '' as $$
  select exists (
    select 1 from private.conversation_members x
    join private.conversation_members y on y.conversation_id = x.conversation_id
    where x.user_id = a and y.user_id = b)
$$;

-- Whether viewer may see when someone was online.
create function private.can_see_presence(viewer uuid, target uuid) returns boolean
language sql stable security definer set search_path = '' as $$
  select private.shares_conversation(viewer, target)
    and not private.is_blocked_between(viewer, target)
    and coalesce((select s.share_last_seen from public.user_settings s where s.user_id = target), false)
$$;

-- Locks the conversation and returns its next counter.
create function private.next_change(conversation uuid) returns bigint
language sql security definer set search_path = '' as $$
  update private.conversations c set change_counter = c.change_counter + 1
  where c.id = conversation returning c.change_counter
$$;

-- Tells every member's devices that something changed. No content.
create function private.hint(conversation uuid, event text, change bigint) returns void
language plpgsql security definer set search_path = '' as $$
declare
  member uuid;
begin
  for member in select m.user_id from private.conversation_members m where m.conversation_id = conversation loop
    perform realtime.send(
      jsonb_build_object('conversation_id', conversation, 'change_seq', change), event, 'user:' || member, true);
  end loop;
end $$;

-- For direct chats: someone else must still be there, and neither may have blocked the other.
create function private.check_can_reach(conversation uuid, uid uuid) returns void
language plpgsql stable security definer set search_path = '' as $$
declare
  other uuid;
begin
  if (select c.type from private.conversations c where c.id = conversation) <> 'direct' then return; end if;
  select m.user_id into other from private.conversation_members m
    where m.conversation_id = conversation and m.user_id <> uid;
  if other is null then raise exception 'not_found'; end if;
  if private.is_blocked_between(uid, other) then raise exception 'blocked'; end if;
end $$;

create function private.card(m private.messages, uid uuid) returns public.message_card
language sql stable security definer set search_path = '' as $$
  select (
    m.id, m.conversation_id, m.seq, m.change_seq, m.sender_id, m.type,
    case when h.hidden then null else m.text end,
    m.reply_to_id, r.sender_id, r.type, case when h.hidden or r.deleted_at is not null or rh.hidden then null else left(r.text, 200) end,
    m.forwarded,
    case when h.hidden then '{}'::jsonb else coalesce((
      select jsonb_object_agg(g.emoji, g.users) from (
        select x.emoji, jsonb_agg(x.user_id order by x.at) as users
        from private.message_reactions x where x.message_id = m.id group by x.emoji) g), '{}'::jsonb) end,
    m.sent_at, m.edited_at, m.deleted_at, h.hidden)::public.message_card
  from (select exists (select 1 from private.hidden_messages y where y.user_id = uid and y.message_id = m.id) as hidden) h
  left join private.messages r on r.id = m.reply_to_id
  left join lateral (
    select exists (select 1 from private.hidden_messages y where y.user_id = uid and y.message_id = r.id) as hidden) rh on true
$$;

-- The message, if the caller is in its conversation.
create function private.require_message(message uuid, uid uuid) returns private.messages
language plpgsql stable security definer set search_path = '' as $$
declare
  found_message private.messages;
begin
  select m.* into found_message from private.messages m where m.id = message;
  if not found or not private.is_member(found_message.conversation_id, uid) then raise exception 'not_found'; end if;
  return found_message;
end $$;

-- Conversations ------------------------------------------------------------------------------------
create function private.open_direct_conversation(other uuid) returns uuid
language plpgsql security definer set search_path = '' as $$
declare
  uid uuid := private.require_user();
  key text;
  result uuid;
begin
  if other is null or other = uid then raise exception 'invalid_user'; end if;
  if not exists (select 1 from public.profiles p where p.id = other and p.username is not null) then
    raise exception 'not_found';
  end if;
  if private.is_blocked_between(uid, other) then raise exception 'blocked'; end if;
  key := least(uid, other)::text || ':' || greatest(uid, other)::text;
  select c.id into result from private.conversations c where c.direct_key = key;
  if found then return result; end if;

  perform private.check_rate(uid, 'open_direct_conversation', 20, interval '1 hour');
  insert into private.conversations (direct_key, created_by) values (key, uid)
    on conflict (direct_key) do nothing returning id into result;
  if result is null then
    select c.id into result from private.conversations c where c.direct_key = key;
  else
    insert into private.conversation_members (conversation_id, user_id) values (result, uid), (result, other);
  end if;
  return result;
end $$;

create function private.get_inbox() returns setof public.inbox_card
language plpgsql stable security definer set search_path = '' as $$
declare
  uid uuid := private.require_user();
begin
  return query
    select c.id, c.type, c.change_counter,
      p.id, p.username, p.display_name, p.avatar_path,
      coalesce(o.last_delivered_seq, 0), coalesce(o.shared_read_seq, 0),
      l.card,
      (select count(*)::int from (
        select 1 from private.messages u
        where u.conversation_id = c.id and u.seq > me.last_read_seq and u.deleted_at is null
          and u.sender_id is distinct from uid
          and not exists (select 1 from private.hidden_messages h where h.user_id = uid and h.message_id = u.id)
        limit 100) x),
      me.pinned, me.archived, me.muted_until
    from private.conversation_members me
    join private.conversations c on c.id = me.conversation_id
    left join private.conversation_members o on o.conversation_id = c.id and o.user_id <> uid and c.type = 'direct'
    left join public.profiles p on p.id = o.user_id
    left join lateral (
      select to_jsonb(private.card(m, uid)) as card from private.messages m
      where m.conversation_id = c.id
        and not exists (select 1 from private.hidden_messages h where h.user_id = uid and h.message_id = m.id)
      order by m.seq desc limit 1) l on true
    where me.user_id = uid and (c.last_message_at is not null or c.created_by = uid);
end $$;

create function private.set_conversation_state(conversation uuid, pin boolean, archive boolean, mute_until timestamptz)
returns void language plpgsql security definer set search_path = '' as $$
declare
  uid uuid := private.require_user();
begin
  update private.conversation_members m
    set pinned = coalesce(pin, m.pinned), archived = coalesce(archive, m.archived), muted_until = mute_until
    where m.conversation_id = conversation and m.user_id = uid;
  if not found then raise exception 'not_found'; end if;
end $$;

-- Messages -----------------------------------------------------------------------------------------
create function private.send_message(message uuid, conversation uuid, body text, reply_to uuid, is_forwarded boolean)
returns public.message_card language plpgsql security definer set search_path = '' as $$
declare
  uid uuid := private.require_user();
  saved private.messages;
  change bigint;
begin
  if message is null then raise exception 'invalid_message'; end if;
  if not private.is_member(conversation, uid) then raise exception 'not_found'; end if;

  -- A retry of something already sent.
  select m.* into saved from private.messages m where m.id = message;
  if found then
    if saved.sender_id is distinct from uid or saved.conversation_id <> conversation then
      raise exception 'invalid_message';
    end if;
    return private.card(saved, uid);
  end if;

  if body is null or char_length(btrim(body)) = 0 or char_length(body) > 4000 then raise exception 'invalid_text'; end if;
  perform private.check_can_reach(conversation, uid);
  if reply_to is not null and not exists (
      select 1 from private.messages m where m.id = reply_to and m.conversation_id = conversation) then
    raise exception 'invalid_reply';
  end if;

  perform pg_advisory_xact_lock(hashtextextended(uid::text || ':send', 0));
  if (select count(*) from private.messages m
      where m.sender_id = uid and m.sent_at > clock_timestamp() - interval '10 seconds') >= 20 then
    raise exception 'rate_limited';
  end if;

  change := private.next_change(conversation);
  insert into private.messages (id, conversation_id, seq, change_seq, sender_id, text, reply_to_id, forwarded)
    values (message, conversation, change, change, uid, body, reply_to, coalesce(is_forwarded, false))
    returning * into saved;
  update private.conversations set last_message_at = saved.sent_at where id = conversation;
  perform private.hint(conversation, 'message', change);
  return private.card(saved, uid);
exception when unique_violation then
  -- Two copies of the same send arrived together.
  select m.* into saved from private.messages m where m.id = message and m.sender_id = uid and m.conversation_id = conversation;
  if not found then raise exception 'invalid_message'; end if;
  return private.card(saved, uid);
end $$;

create function private.edit_message(message uuid, body text) returns public.message_card
language plpgsql security definer set search_path = '' as $$
declare
  uid uuid := private.require_user();
  m private.messages := private.require_message(message, uid);
  change bigint;
begin
  if body is null or char_length(btrim(body)) = 0 or char_length(body) > 4000 then raise exception 'invalid_text'; end if;
  if m.sender_id is distinct from uid then raise exception 'not_allowed'; end if;
  perform private.check_can_reach(m.conversation_id, uid);
  change := private.next_change(m.conversation_id);
  -- Checked after the lock, so an unsend cannot slip in between.
  update private.messages x set text = btrim(body), edited_at = clock_timestamp(), change_seq = change
    where x.id = message and x.deleted_at is null and x.type = 'text' and x.sent_at > now() - interval '24 hours'
    returning * into m;
  if not found then raise exception 'not_allowed'; end if;
  perform private.hint(m.conversation_id, 'message', change);
  return private.card(m, uid);
end $$;

-- Removes a message for everyone. No time limit, and allowed even when blocked.
create function private.unsend_message(message uuid) returns public.message_card
language plpgsql security definer set search_path = '' as $$
declare
  uid uuid := private.require_user();
  m private.messages := private.require_message(message, uid);
  change bigint;
begin
  if m.sender_id is distinct from uid then raise exception 'not_allowed'; end if;
  if m.deleted_at is not null then return private.card(m, uid); end if;
  change := private.next_change(m.conversation_id);
  delete from private.message_reactions r where r.message_id = message;
  update private.messages x
    set text = null, reply_to_id = null, forwarded = false, edited_at = null,
        deleted_at = clock_timestamp(), change_seq = change
    where x.id = message returning * into m;
  -- Replies that quoted it must be fetched again without the quote.
  update private.messages x set change_seq = change where x.reply_to_id = message;
  perform private.hint(m.conversation_id, 'message', change);
  return private.card(m, uid);
end $$;

create function private.set_reaction(message uuid, new_emoji text) returns public.message_card
language plpgsql security definer set search_path = '' as $$
declare
  uid uuid := private.require_user();
  m private.messages := private.require_message(message, uid);
  change bigint;
begin
  if new_emoji is not null and char_length(new_emoji) not between 1 and 32 then raise exception 'invalid_emoji'; end if;
  perform private.check_can_reach(m.conversation_id, uid);
  perform private.check_rate(uid, 'set_reaction', 60, interval '1 minute');
  change := private.next_change(m.conversation_id);
  update private.messages x set change_seq = change where x.id = message and x.deleted_at is null returning * into m;
  if not found then raise exception 'not_allowed'; end if;
  if new_emoji is null then
    delete from private.message_reactions r where r.message_id = message and r.user_id = uid;
  else
    insert into private.message_reactions (message_id, user_id, emoji) values (message, uid, new_emoji)
      on conflict (message_id, user_id) do update set emoji = excluded.emoji;
  end if;
  perform private.hint(m.conversation_id, 'message', change);
  return private.card(m, uid);
end $$;

create function private.hide_message(message uuid) returns public.message_card
language plpgsql security definer set search_path = '' as $$
declare
  uid uuid := private.require_user();
  m private.messages := private.require_message(message, uid);
  change bigint;
begin
  insert into private.hidden_messages (user_id, message_id) values (uid, message) on conflict do nothing;
  -- So the user's other devices hide it too.
  change := private.next_change(m.conversation_id);
  update private.messages x set change_seq = change where x.id = message returning * into m;
  perform realtime.send(
    jsonb_build_object('conversation_id', m.conversation_id, 'change_seq', change), 'message', 'user:' || uid, true);
  return private.card(m, uid);
end $$;

create function private.sync_messages(conversation uuid, after_change bigint, max_rows int)
returns setof public.message_card language plpgsql stable security definer set search_path = '' as $$
declare
  uid uuid := private.require_user();
begin
  if not private.is_member(conversation, uid) then raise exception 'not_found'; end if;
  return query
    select (private.card(m, uid)).* from private.messages m
    where m.conversation_id = conversation and m.change_seq > coalesce(after_change, 0)
    order by m.change_seq, m.seq limit least(greatest(coalesce(max_rows, 200), 1), 200);
end $$;

create function private.page_messages(conversation uuid, before_seq bigint, max_rows int)
returns setof public.message_card language plpgsql stable security definer set search_path = '' as $$
declare
  uid uuid := private.require_user();
begin
  if not private.is_member(conversation, uid) then raise exception 'not_found'; end if;
  return query
    select (private.card(m, uid)).* from private.messages m
    where m.conversation_id = conversation and (before_seq is null or m.seq < before_seq)
    order by m.seq desc limit least(greatest(coalesce(max_rows, 50), 1), 100);
end $$;

-- Receipts -----------------------------------------------------------------------------------------
create function private.mark(conversation uuid, up_to bigint, is_read boolean) returns void
language plpgsql security definer set search_path = '' as $$
declare
  uid uuid := private.require_user();
  shares boolean := coalesce((select s.share_read_receipts from public.user_settings s where s.user_id = uid), true);
  before private.conversation_members;
  after private.conversation_members;
  newest bigint;
begin
  select m.* into before from private.conversation_members m
    where m.conversation_id = conversation and m.user_id = uid for update;
  if not found then raise exception 'not_found'; end if;
  select coalesce(max(m.seq), 0) into newest from private.messages m where m.conversation_id = conversation;
  update private.conversation_members m set
      last_delivered_seq = greatest(m.last_delivered_seq, least(up_to, newest)),
      last_read_seq = case when is_read then greatest(m.last_read_seq, least(up_to, newest)) else m.last_read_seq end,
      shared_read_seq = case when is_read and shares then greatest(m.shared_read_seq, least(up_to, newest)) else m.shared_read_seq end
    where m.conversation_id = conversation and m.user_id = uid
    returning m.* into after;
  if before.last_delivered_seq <> after.last_delivered_seq or before.shared_read_seq <> after.shared_read_seq then
    perform private.hint(conversation, 'receipt', 0);
  elsif before.last_read_seq <> after.last_read_seq then
    -- Only the reader's own devices need to know.
    perform realtime.send(jsonb_build_object('conversation_id', conversation, 'change_seq', 0), 'receipt', 'user:' || uid, true);
  end if;
end $$;

-- Presence -----------------------------------------------------------------------------------------
create function private.touch_last_seen() returns void
language plpgsql security definer set search_path = '' as $$
declare
  uid uuid := private.require_user();
begin
  if (select s.share_last_seen from public.user_settings s where s.user_id = uid) then
    insert into private.last_seen (user_id, at) values (uid, now())
      on conflict (user_id) do update set at = excluded.at;
  else
    delete from private.last_seen l where l.user_id = uid;
  end if;
end $$;

create function private.get_last_seen(target uuid) returns timestamptz
language plpgsql stable security definer set search_path = '' as $$
declare
  uid uuid := private.require_user();
begin
  if not private.can_see_presence(uid, target) then return null; end if;
  return (select l.at from private.last_seen l where l.user_id = target);
end $$;

-- Turning last seen off also forgets it.
create function private.forget_last_seen() returns trigger
language plpgsql security definer set search_path = '' as $$
begin
  delete from private.last_seen l where l.user_id = new.user_id;
  return null;
end $$;
create trigger last_seen_off after update on public.user_settings
  for each row when (old.share_last_seen and not new.share_last_seen) execute function private.forget_last_seen();

-- What the app calls -------------------------------------------------------------------------------
create function public.open_direct_conversation(user_id uuid) returns uuid
language sql security invoker set search_path = '' as $$ select private.open_direct_conversation($1) $$;
create function public.get_inbox() returns setof public.inbox_card
language sql stable security invoker set search_path = '' as $$ select * from private.get_inbox() $$;
create function public.set_conversation_state(conversation_id uuid, pinned boolean, archived boolean, muted_until timestamptz) returns void
language sql security invoker set search_path = '' as $$ select private.set_conversation_state($1, $2, $3, $4) $$;
create function public.send_message(message_id uuid, conversation_id uuid, body text, reply_to_id uuid default null, forwarded boolean default false)
returns setof public.message_card language sql security invoker set search_path = '' as $$ select * from private.send_message($1, $2, $3, $4, $5) $$;
create function public.edit_message(message_id uuid, body text) returns setof public.message_card
language sql security invoker set search_path = '' as $$ select * from private.edit_message($1, $2) $$;
create function public.unsend_message(message_id uuid) returns setof public.message_card
language sql security invoker set search_path = '' as $$ select * from private.unsend_message($1) $$;
create function public.set_reaction(message_id uuid, emoji text) returns setof public.message_card
language sql security invoker set search_path = '' as $$ select * from private.set_reaction($1, $2) $$;
create function public.hide_message(message_id uuid) returns setof public.message_card
language sql security invoker set search_path = '' as $$ select * from private.hide_message($1) $$;
create function public.sync_messages(conversation_id uuid, after_change bigint, max_rows int default 200) returns setof public.message_card
language sql stable security invoker set search_path = '' as $$ select * from private.sync_messages($1, $2, $3) $$;
create function public.page_messages(conversation_id uuid, before_seq bigint, max_rows int default 50) returns setof public.message_card
language sql stable security invoker set search_path = '' as $$ select * from private.page_messages($1, $2, $3) $$;
create function public.mark_delivered(conversation_id uuid, up_to bigint) returns void
language sql security invoker set search_path = '' as $$ select private.mark($1, $2, false) $$;
create function public.mark_read(conversation_id uuid, up_to bigint) returns void
language sql security invoker set search_path = '' as $$ select private.mark($1, $2, true) $$;
create function public.touch_last_seen() returns void
language sql security invoker set search_path = '' as $$ select private.touch_last_seen() $$;
create function public.get_last_seen(user_id uuid) returns timestamptz
language sql stable security invoker set search_path = '' as $$ select private.get_last_seen($1) $$;

-- Realtime -----------------------------------------------------------------------------------------
-- The UUID after a prefix, or null when the topic is not exactly that shape.
create function private.topic_id(topic text, prefix text) returns uuid
language sql immutable set search_path = '' as $$
  select case when topic ~ ('^' || prefix || ':[0-9a-f]{8}(-[0-9a-f]{4}){3}-[0-9a-f]{12}$')
    then substr(topic, char_length(prefix) + 2)::uuid end
$$;

create function private.may_receive(topic text, extension text) returns boolean
language sql stable security definer set search_path = '' as $$
  select coalesce(case extension
    when 'broadcast' then
      private.topic_id(topic, 'user') = (select auth.uid())
      or private.is_member(private.topic_id(topic, 'conversation'), (select auth.uid()))
    when 'presence' then
      private.topic_id(topic, 'presence') = (select auth.uid())
      or private.can_see_presence((select auth.uid()), private.topic_id(topic, 'presence'))
  end, false)
$$;

create function private.may_send(topic text, extension text) returns boolean
language sql stable security definer set search_path = '' as $$
  select coalesce(case extension
    when 'broadcast' then private.is_member(private.topic_id(topic, 'conversation'), (select auth.uid()))
    when 'presence' then
      private.topic_id(topic, 'presence') = (select auth.uid())
      and (select s.share_last_seen from public.user_settings s where s.user_id = (select auth.uid()))
  end, false)
$$;

create policy "receive allowed topics" on realtime.messages for select to authenticated
  using (private.may_receive((select realtime.topic()), extension));
create policy "send to allowed topics" on realtime.messages for insert to authenticated
  with check (private.may_send((select realtime.topic()), extension));

-- Grants -------------------------------------------------------------------------------------------
revoke execute on all functions in schema private from public, anon;
revoke execute on all functions in schema public from public, anon;
revoke execute on function
  private.is_member(uuid, uuid), private.shares_conversation(uuid, uuid), private.can_see_presence(uuid, uuid),
  private.next_change(uuid), private.hint(uuid, text, bigint), private.check_can_reach(uuid, uuid),
  private.card(private.messages, uuid), private.require_message(uuid, uuid), private.forget_last_seen(),
  private.topic_id(text, text)
from authenticated;
grant execute on function
  private.open_direct_conversation(uuid), private.get_inbox(),
  private.set_conversation_state(uuid, boolean, boolean, timestamptz),
  private.send_message(uuid, uuid, text, uuid, boolean), private.edit_message(uuid, text), private.unsend_message(uuid),
  private.set_reaction(uuid, text), private.hide_message(uuid), private.sync_messages(uuid, bigint, int),
  private.page_messages(uuid, bigint, int), private.mark(uuid, bigint, boolean), private.touch_last_seen(),
  private.get_last_seen(uuid), private.may_receive(text, text), private.may_send(text, text),
  public.open_direct_conversation(uuid), public.get_inbox(),
  public.set_conversation_state(uuid, boolean, boolean, timestamptz),
  public.send_message(uuid, uuid, text, uuid, boolean), public.edit_message(uuid, text), public.unsend_message(uuid),
  public.set_reaction(uuid, text), public.hide_message(uuid), public.sync_messages(uuid, bigint, int),
  public.page_messages(uuid, bigint, int), public.mark_delivered(uuid, bigint), public.mark_read(uuid, bigint),
  public.touch_last_seen(), public.get_last_seen(uuid)
to authenticated;

-- Group chats: up to 32 friends, end-to-end encrypted like every chat (each message is locked for every phone in
-- the group). Admins add, remove and rename; anyone can leave. Someone who left keeps what came before and gets
-- nothing after. Only phones on 0.18.0 or later can be in a group (e2e level 4), so no old app sees one.

alter table private.conversations add column title text
  check (title is null or char_length(btrim(title)) between 1 and 50);
alter table private.conversation_members add column admin boolean not null default false;
-- Set when a member leaves or is removed: the change that did it. They keep what came before.
alter table private.conversation_members add column left_seq bigint;

create function private.group_max() returns int language sql immutable set search_path = '' as $$ select 32 $$;
create function private.group_level() returns int language sql immutable set search_path = '' as $$ select 4 $$;

create function private.is_active_member(conversation uuid, uid uuid) returns boolean
language sql stable security definer set search_path = '' as $$
  select exists (select 1 from private.conversation_members m
    where m.conversation_id = conversation and m.user_id = uid and m.left_seq is null)
$$;

-- What a member who left may still read: everything up to the change that took them out.
create function private.left_seq(conversation uuid, uid uuid) returns bigint
language sql stable security definer set search_path = '' as $$
  select m.left_seq from private.conversation_members m where m.conversation_id = conversation and m.user_id = uid
$$;

-- Every change to a chat passes here: someone who left can still read but change nothing.
create or replace function private.next_change(conversation uuid) returns bigint
language plpgsql security definer set search_path = '' as $$
declare
  actor uuid := (select auth.uid());
  result bigint;
begin
  if actor is not null and exists (select 1 from private.conversation_members m
      where m.conversation_id = conversation and m.user_id = actor and m.left_seq is not null) then
    raise exception 'not_member';
  end if;
  update private.conversations c set change_counter = c.change_counter + 1
    where c.id = conversation returning c.change_counter into result;
  return result;
end $$;

create or replace function private.check_can_reach(conversation uuid, uid uuid) returns void
language plpgsql stable security definer set search_path = '' as $$
declare
  other uuid;
begin
  if (select c.type from private.conversations c where c.id = conversation) = 'group' then
    if not private.is_active_member(conversation, uid) then raise exception 'not_member'; end if;
    return;
  end if;
  if not coalesce((select m.accepted from private.conversation_members m
      where m.conversation_id = conversation and m.user_id = uid), false) then
    raise exception 'not_accepted';
  end if;
  if (select c.type from private.conversations c where c.id = conversation) <> 'direct' then return; end if;
  select m.user_id into other from private.conversation_members m
    where m.conversation_id = conversation and m.user_id <> uid;
  if other is null then raise exception 'not_found'; end if;
  if private.is_blocked_between(uid, other) then raise exception 'blocked'; end if;
  if not private.are_friends(uid, other) then raise exception 'not_friends'; end if;
end $$;

-- A group's words never reach the server readable.
create function private.groups_encrypted_only() returns trigger
language plpgsql security definer set search_path = '' as $$
begin
  if new.type not in ('encrypted', 'notice')
      and (select c.type from private.conversations c where c.id = new.conversation_id) = 'group' then
    raise exception 'encrypted_only';
  end if;
  return new;
end $$;
create trigger groups_encrypted_only before insert on private.messages
  for each row execute function private.groups_encrypted_only();

-- Realtime hints: to members, and to one who just left, for the change that took them out.
create or replace function private.hint(conversation uuid, event text, change bigint) returns void
language plpgsql security definer set search_path = '' as $$
declare
  member uuid;
begin
  for member in select m.user_id from private.conversation_members m
      where m.conversation_id = conversation and (m.left_seq is null or (change > 0 and m.left_seq >= change)) loop
    perform realtime.send(
      jsonb_build_object('conversation_id', conversation, 'change_seq', change), event, 'user:' || member, true);
  end loop;
end $$;

create or replace function private.may_see_keys(uid uuid, other uuid) returns boolean
language sql stable security definer set search_path = '' as $$
  select uid = other or (
    not private.is_blocked_between(uid, other)
    and exists (select 1 from private.conversation_members a join private.conversation_members b on a.conversation_id = b.conversation_id
      where a.user_id = uid and b.user_id = other and a.left_seq is null and b.left_seq is null))
$$;

create or replace function private.may_send(topic text, extension text) returns boolean
language sql stable security definer set search_path = '' as $$
  select coalesce(case extension
    when 'broadcast' then private.is_active_member(private.topic_id(topic, 'conversation'), (select auth.uid()))
      and private.all_accepted(private.topic_id(topic, 'conversation'))
    when 'presence' then
      private.topic_id(topic, 'presence') = (select auth.uid())
      and (select s.share_last_seen from public.user_settings s where s.user_id = (select auth.uid()))
  end, false)
$$;

create or replace function private.may_receive(topic text, extension text) returns boolean
language sql stable security definer set search_path = '' as $$
  select coalesce(case extension
    when 'broadcast' then
      private.topic_id(topic, 'user') = (select auth.uid())
      or private.is_active_member(private.topic_id(topic, 'conversation'), (select auth.uid()))
    when 'presence' then
      private.topic_id(topic, 'presence') = (select auth.uid())
      or private.can_see_presence((select auth.uid()), private.topic_id(topic, 'presence'))
  end, false)
$$;

create or replace function private.sync_messages(conversation uuid, after_change bigint, max_rows integer) returns setof public.message_card
language plpgsql stable security definer set search_path = '' as $$
declare
  uid uuid := private.require_user();
  gone bigint;
begin
  if not private.is_member(conversation, uid) then raise exception 'not_found'; end if;
  gone := private.left_seq(conversation, uid);
  return query
    select (private.card(m, uid)).* from private.messages m
    where m.conversation_id = conversation and m.change_seq > coalesce(after_change, 0) and m.seq <= coalesce(gone, m.seq)
    order by m.change_seq, m.seq limit least(greatest(coalesce(max_rows, 200), 1), 200);
end $$;

create or replace function private.page_messages(conversation uuid, before_seq bigint, max_rows integer) returns setof public.message_card
language plpgsql stable security definer set search_path = '' as $$
declare
  uid uuid := private.require_user();
  gone bigint;
begin
  if not private.is_member(conversation, uid) then raise exception 'not_found'; end if;
  gone := private.left_seq(conversation, uid);
  return query
    select (private.card(m, uid)).* from private.messages m
    where m.conversation_id = conversation and (before_seq is null or m.seq < before_seq) and m.seq <= coalesce(gone, m.seq)
    order by m.seq desc limit least(greatest(coalesce(max_rows, 50), 1), 100);
end $$;

-- Encrypted messages: an envelope for every phone of every current member; a group has many more.
create or replace function private.check_envelopes(conversation uuid, uid uuid, device integer, envelopes jsonb) returns void
language plpgsql stable security definer set search_path = '' as $$
declare
  wanted text[];
  given text[];
begin
  perform private.require_device(uid, device);
  if envelopes is null or jsonb_typeof(envelopes) <> 'array' or jsonb_array_length(envelopes) not between 1 and 400 then
    raise exception 'invalid_message';
  end if;
  if not exists (select 1 from private.e2e_devices d join private.conversation_members m on m.user_id = d.user_id
      where m.conversation_id = conversation and d.user_id <> uid and m.left_seq is null) then
    raise exception 'no_keys';
  end if;
  select coalesce(array_agg(k order by k), '{}') into wanted from (
    select d.user_id::text || ':' || d.device_id::text k
    from private.e2e_devices d join private.conversation_members m on m.user_id = d.user_id
    where m.conversation_id = conversation and m.left_seq is null and not (d.user_id = uid and d.device_id = device)) s;
  select coalesce(array_agg(k order by k), '{}') into given from (
    select (e ->> 'user') || ':' || (e ->> 'device') k from jsonb_array_elements(envelopes) e) s;
  if wanted <> given then raise exception 'devices_changed'; end if;
  if exists (select 1 from jsonb_array_elements(envelopes) e
      where (e ->> 'kind') not in ('2', '3') or char_length(coalesce(e ->> 'body', '')) not between 1 and 100000) then
    raise exception 'invalid_message';
  end if;
end $$;

create or replace function private.send_encrypted(message uuid, conversation uuid, device integer, envelopes jsonb, reply_to uuid, is_forwarded boolean, files jsonb)
returns public.message_card
language plpgsql security definer set search_path = '' as $$
declare
  uid uuid := private.require_user();
  sent public.message_card;
  existing private.messages;
  stored jsonb;
  shown text;
begin
  perform private.require_device(uid, device);
  if envelopes is null or jsonb_typeof(envelopes) <> 'array' or jsonb_array_length(envelopes) not between 1 and 400 then
    raise exception 'invalid_message';
  end if;
  -- A retry of something already sent.
  select m.* into existing from private.messages m where m.id = message;
  if found then return private.post_message(message, conversation, 'encrypted', null, null, reply_to, is_forwarded); end if;
  if not private.is_member(conversation, uid) then raise exception 'not_found'; end if;
  perform private.check_can_reach(conversation, uid);
  perform private.check_envelopes(conversation, uid, device, envelopes);
  if files is not null and jsonb_typeof(files) = 'object' then
    stored := jsonb_strip_nulls(jsonb_build_object(
      'path', private.check_encrypted_file(conversation, uid, message, files ->> 'path'),
      'thumb_path', private.check_encrypted_file(conversation, uid, message, files ->> 'thumb_path'),
      'once', case when files ->> 'once' = 'true' and files ->> 'path' is not null then true end));
    shown := private.check_encrypted_file(conversation, uid, message, files ->> 'preview_path');
    if stored = '{}'::jsonb then stored := null; end if;
  end if;
  sent := private.post_message(message, conversation, 'encrypted', null, null, reply_to, is_forwarded);
  update private.messages x set sender_device = device, media = stored,
      preview = case when shown is null then null else jsonb_build_object('image_path', shown) end
    where x.id = message;
  insert into private.message_envelopes (message_id, user_id, device_id, kind, body)
    select message, (e ->> 'user')::uuid, (e ->> 'device')::int, (e ->> 'kind')::smallint, e ->> 'body'
    from jsonb_array_elements(envelopes) e;
  return private.card((select x from private.messages x where x.id = message), uid);
exception when invalid_text_representation or numeric_value_out_of_range then
  raise exception 'invalid_message';
end $$;

-- Pushes: not to members who left; a group message carries the group's name.
create or replace function private.queue_message_push() returns trigger
language plpgsql security definer set search_path = '' as $$
declare
  sender public.profiles;
  chat private.conversations;
begin
  select p.* into sender from public.profiles p where p.id = new.sender_id;
  select c.* into chat from private.conversations c where c.id = new.conversation_id;
  insert into private.push_outbox (kind, recipient_id, payload, dedupe_key)
    select 'message', m.user_id, jsonb_build_object(
        'conversationId', new.conversation_id, 'messageId', new.id, 'seq', new.seq::text, 'senderId', new.sender_id,
        'senderName', coalesce(m.nickname, nullif(sender.display_name, ''), sender.username, ''), 'type', case when s.show_preview and m.accepted then case when new.media ->> 'once' = 'true' then 'once'
            when new.media ->> 'sticker' = 'true' then 'sticker'
            when new.type = 'gif' then coalesce(new.media ->> 'kind', 'gif') else new.type end else '' end,
        'request', (not m.accepted)::text, 'senderAvatar', coalesce(sender.avatar_path, ''),
        'preview', case when s.show_preview and m.accepted and new.media ->> 'once' is distinct from 'true' then left(coalesce(new.text, case when new.type = 'file' then new.media ->> 'file_name' end, ''), 300) else '' end,
        'sentAt', (extract(epoch from new.sent_at) * 1000)::bigint::text,
        'groupName', case when chat.type = 'group' then coalesce(chat.title, '') end),
      'message:' || new.id || ':' || m.user_id
    from private.conversation_members m
    join public.user_settings s on s.user_id = m.user_id
    where m.conversation_id = new.conversation_id and m.user_id is distinct from new.sender_id
      and m.left_seq is null
      -- A call announces itself.
      and new.type not in ('call', 'notice')
      and s.notify_messages and (m.muted_until is null or m.muted_until <= now())
      and not private.is_blocked_between(new.sender_id, m.user_id)
      -- A request is announced once, without its words.
      and (m.accepted or (not m.declined and not exists (
        select 1 from private.messages e where e.conversation_id = new.conversation_id and e.id <> new.id)))
      and exists (select 1 from private.devices d where d.user_id = m.user_id)
    on conflict (dedupe_key) do nothing;
  return null;
end $$;

-- The chat list -------------------------------------------------------------------------------------------
alter type public.inbox_card add attribute title text;
alter type public.inbox_card add attribute member_ids uuid[];
alter type public.inbox_card add attribute is_admin boolean;
alter type public.inbox_card add attribute has_left boolean;

create or replace function private.get_inbox() returns setof public.inbox_card
language plpgsql stable security definer set search_path = '' as $$
declare
  uid uuid := private.require_user();
begin
  return query
    select c.id, c.type, c.change_counter,
      p.id, p.username, p.display_name, p.avatar_path,
      -- In a group the ticks follow the slowest member.
      case when c.type = 'group' then coalesce(g.delivered, 0) else coalesce(case when o.accepted then o.last_delivered_seq end, 0) end,
      case when c.type = 'group' then coalesce(g.seen, 0) else coalesce(case when o.accepted then o.shared_read_seq end, 0) end,
      l.card,
      (select count(*)::int from (
        select 1 from private.messages u
        where u.conversation_id = c.id and u.seq > me.last_read_seq and u.deleted_at is null
          and u.seq <= coalesce(me.left_seq, u.seq)
          and u.sender_id is distinct from uid
          and not exists (select 1 from private.hidden_messages h where h.user_id = uid and h.message_id = u.id)
        limit 100) x),
      me.pinned, me.archived, me.muted_until, me.accepted, coalesce(o.accepted, true), me.nickname, c.pinned_message_id, c.disappear_seconds,
      c.title,
      case when c.type = 'group' then (select array_agg(a.user_id order by a.joined_at, a.user_id) from private.conversation_members a
        where a.conversation_id = c.id and a.left_seq is null) end,
      me.admin, me.left_seq is not null
    from private.conversation_members me
    join private.conversations c on c.id = me.conversation_id
    left join private.conversation_members o on o.conversation_id = c.id and o.user_id <> uid and c.type = 'direct'
    left join public.profiles p on p.id = o.user_id
    left join lateral (
      select min(x.last_delivered_seq) delivered, min(x.shared_read_seq) seen from private.conversation_members x
      where c.type = 'group' and x.conversation_id = c.id and x.user_id <> uid and x.left_seq is null) g on true
    left join lateral (
      select to_jsonb(private.card(m, uid)) as card from private.messages m
      where m.conversation_id = c.id and m.seq <= coalesce(me.left_seq, m.seq)
        and not exists (select 1 from private.hidden_messages h where h.user_id = uid and h.message_id = m.id)
      order by m.seq desc limit 1) l on true
    where me.user_id = uid and not me.declined and (c.last_message_at is not null or me.accepted)
      -- A deleted chat comes back with the next message.
      and (not me.removed or l.card is not null);
end $$;

-- Groups -----------------------------------------------------------------------------------------------------
-- Someone may be put in a group by a friend whose phones all understand groups.
create function private.check_can_add(adder uuid, member uuid) returns void
language plpgsql stable security definer set search_path = '' as $$
begin
  if member is null or member = adder then raise exception 'invalid_members'; end if;
  if private.is_blocked_between(adder, member) or not private.are_friends(adder, member) then raise exception 'not_friends'; end if;
  if not exists (select 1 from private.e2e_devices d where d.user_id = member)
      or exists (select 1 from private.e2e_devices d where d.user_id = member and d.level < private.group_level()) then
    raise exception 'needs_update';
  end if;
end $$;

create function private.name_of(uid uuid) returns text
language sql stable security definer set search_path = '' as $$
  select coalesce(nullif(p.display_name, ''), p.username, '') from public.profiles p where p.id = uid
$$;

create function private.group_notice(conversation uuid, uid uuid, body jsonb) returns bigint
language plpgsql security definer set search_path = '' as $$
declare
  change bigint := private.next_change(conversation);
begin
  insert into private.messages (id, conversation_id, seq, change_seq, sender_id, type, text)
    values (gen_random_uuid(), conversation, change, change, uid, 'notice', 'group:' || body::text);
  update private.conversations c set last_message_at = now() where c.id = conversation;
  return change;
end $$;

create function private.require_admin(conversation uuid, uid uuid) returns void
language plpgsql stable security definer set search_path = '' as $$
begin
  if (select c.type from private.conversations c where c.id = conversation) is distinct from 'group' then raise exception 'not_found'; end if;
  if not private.is_active_member(conversation, uid) then raise exception 'not_member'; end if;
  if not (select m.admin from private.conversation_members m where m.conversation_id = conversation and m.user_id = uid) then
    raise exception 'not_admin';
  end if;
end $$;

create function private.create_group(group_id uuid, name text, members uuid[]) returns uuid
language plpgsql security definer set search_path = '' as $$
declare
  uid uuid := private.require_user();
  wanted uuid[];
  member uuid;
  change bigint;
begin
  name := btrim(coalesce(name, ''));
  if group_id is null or char_length(name) not between 1 and 50 then raise exception 'invalid_name'; end if;
  -- A retry of one already made.
  if exists (select 1 from private.conversations c where c.id = group_id) then
    if private.is_member(group_id, uid) then return group_id; end if;
    raise exception 'invalid_input';
  end if;
  wanted := array(select distinct x from unnest(coalesce(members, '{}')) x where x is not null and x <> uid);
  if cardinality(wanted) not between 1 and private.group_max() - 1 then raise exception 'invalid_members'; end if;
  perform private.check_rate(uid, 'create_group', 10, interval '1 hour');
  if exists (select 1 from private.e2e_devices d where d.user_id = uid and d.level < private.group_level())
      or not exists (select 1 from private.e2e_devices d where d.user_id = uid) then
    raise exception 'needs_update';
  end if;
  foreach member in array wanted loop perform private.check_can_add(uid, member); end loop;
  insert into private.conversations (id, type, title, created_by) values (group_id, 'group', name, uid);
  insert into private.conversation_members (conversation_id, user_id, accepted, admin) values (group_id, uid, true, true);
  insert into private.conversation_members (conversation_id, user_id, accepted, admin)
    select group_id, x, true, false from unnest(wanted) x;
  change := private.group_notice(group_id, uid, jsonb_build_object('k', 'created', 'name', name));
  perform private.hint(group_id, 'message', change);
  return group_id;
end $$;

create function private.add_group_members(conversation uuid, members uuid[]) returns void
language plpgsql security definer set search_path = '' as $$
declare
  uid uuid := private.require_user();
  wanted uuid[];
  member uuid;
  change bigint;
begin
  perform private.require_admin(conversation, uid);
  wanted := array(select distinct x from unnest(coalesce(members, '{}')) x
    where x is not null and not private.is_active_member(conversation, x));
  if cardinality(wanted) = 0 then return; end if;
  perform private.check_rate(uid, 'add_group_members', 50, interval '1 hour');
  if (select count(*) from private.conversation_members m where m.conversation_id = conversation and m.left_seq is null)
      + cardinality(wanted) > private.group_max() then
    raise exception 'group_full';
  end if;
  foreach member in array wanted loop
    perform private.check_can_add(uid, member);
    change := private.group_notice(conversation, uid, jsonb_build_object('k', 'added', 'user', member, 'name', private.name_of(member)));
    insert into private.conversation_members (conversation_id, user_id, accepted, admin) values (conversation, member, true, false)
      on conflict (conversation_id, user_id) do update set left_seq = null, admin = false, removed = false, declined = false, accepted = true;
  end loop;
  perform private.hint(conversation, 'message', change);
end $$;

create function private.remove_group_member(conversation uuid, member uuid) returns void
language plpgsql security definer set search_path = '' as $$
declare
  uid uuid := private.require_user();
  change bigint;
begin
  perform private.require_admin(conversation, uid);
  if member = uid then raise exception 'invalid_members'; end if;
  if not private.is_active_member(conversation, member) then raise exception 'not_found'; end if;
  change := private.group_notice(conversation, uid, jsonb_build_object('k', 'removed', 'user', member, 'name', private.name_of(member)));
  update private.conversation_members m set left_seq = change, admin = false
    where m.conversation_id = conversation and m.user_id = member;
  perform private.hint(conversation, 'message', change);
end $$;

create function private.leave_group(conversation uuid) returns void
language plpgsql security definer set search_path = '' as $$
declare
  uid uuid := private.require_user();
  change bigint;
begin
  if (select c.type from private.conversations c where c.id = conversation) is distinct from 'group' then raise exception 'not_found'; end if;
  if not private.is_active_member(conversation, uid) then return; end if;
  change := private.group_notice(conversation, uid, jsonb_build_object('k', 'left'));
  update private.conversation_members m set left_seq = change, admin = false
    where m.conversation_id = conversation and m.user_id = uid;
  -- A group is never left without an admin while anyone is in it.
  if not exists (select 1 from private.conversation_members m where m.conversation_id = conversation and m.left_seq is null and m.admin) then
    update private.conversation_members m set admin = true
      where (m.conversation_id, m.user_id) = (select x.conversation_id, x.user_id from private.conversation_members x
        where x.conversation_id = conversation and x.left_seq is null order by x.joined_at, x.user_id limit 1);
  end if;
  perform private.hint(conversation, 'message', change);
end $$;

create function private.rename_group(conversation uuid, name text) returns void
language plpgsql security definer set search_path = '' as $$
declare
  uid uuid := private.require_user();
  change bigint;
begin
  perform private.require_admin(conversation, uid);
  name := btrim(coalesce(name, ''));
  if char_length(name) not between 1 and 50 then raise exception 'invalid_name'; end if;
  if (select c.title from private.conversations c where c.id = conversation) = name then return; end if;
  perform private.check_rate(uid, 'rename_group', 30, interval '1 hour');
  update private.conversations c set title = name where c.id = conversation;
  change := private.group_notice(conversation, uid, jsonb_build_object('k', 'renamed', 'name', name));
  perform private.hint(conversation, 'message', change);
end $$;

create function private.set_group_admin(conversation uuid, member uuid, make boolean) returns void
language plpgsql security definer set search_path = '' as $$
declare
  uid uuid := private.require_user();
  change bigint;
begin
  perform private.require_admin(conversation, uid);
  if member = uid then raise exception 'invalid_members'; end if;
  if not private.is_active_member(conversation, member) then raise exception 'not_found'; end if;
  if (select m.admin from private.conversation_members m where m.conversation_id = conversation and m.user_id = member) = coalesce(make, false) then return; end if;
  update private.conversation_members m set admin = coalesce(make, false) where m.conversation_id = conversation and m.user_id = member;
  change := private.group_notice(conversation, uid, jsonb_build_object('k', case when make then 'admin' else 'not_admin' end,
    'user', member, 'name', private.name_of(member)));
  perform private.hint(conversation, 'message', change);
end $$;

create function private.get_group_members(conversation uuid)
returns table (user_id uuid, username text, display_name text, avatar_path text, admin boolean)
language plpgsql stable security definer set search_path = '' as $$
declare
  uid uuid := private.require_user();
begin
  -- Who is in it now is for those in it now.
  if (select c.type from private.conversations c where c.id = conversation) is distinct from 'group'
      or not private.is_active_member(conversation, uid) then
    raise exception 'not_found';
  end if;
  return query select m.user_id, p.username, p.display_name, p.avatar_path, m.admin
    from private.conversation_members m join public.profiles p on p.id = m.user_id
    where m.conversation_id = conversation and m.left_seq is null
    order by m.admin desc, m.joined_at, m.user_id;
end $$;

-- Who has a message of mine, and who read it.
create function private.group_message_info(message uuid)
returns table (user_id uuid, display_name text, delivered_at timestamptz, read_at timestamptz)
language plpgsql stable security definer set search_path = '' as $$
declare
  uid uuid := private.require_user();
  m private.messages := private.require_message(message, uid);
begin
  if m.sender_id is distinct from uid then raise exception 'not_allowed'; end if;
  return query select x.user_id, private.name_of(x.user_id),
    (select min(l.at) from private.receipt_log l where l.conversation_id = m.conversation_id and l.user_id = x.user_id and l.kind = 'delivered' and l.up_to >= m.seq),
    (select min(l.at) from private.receipt_log l where l.conversation_id = m.conversation_id and l.user_id = x.user_id and l.kind = 'read' and l.up_to >= m.seq)
  from private.conversation_members x
  where x.conversation_id = m.conversation_id and x.user_id <> uid and x.left_seq is null
  order by x.joined_at, x.user_id;
end $$;

create function public.create_group(group_id uuid, name text, members uuid[]) returns uuid
language sql security invoker set search_path = '' as $$ select private.create_group($1, $2, $3) $$;
create function public.add_group_members(conversation_id uuid, members uuid[]) returns void
language sql security invoker set search_path = '' as $$ select private.add_group_members($1, $2) $$;
create function public.remove_group_member(conversation_id uuid, user_id uuid) returns void
language sql security invoker set search_path = '' as $$ select private.remove_group_member($1, $2) $$;
create function public.leave_group(conversation_id uuid) returns void
language sql security invoker set search_path = '' as $$ select private.leave_group($1) $$;
create function public.rename_group(conversation_id uuid, name text) returns void
language sql security invoker set search_path = '' as $$ select private.rename_group($1, $2) $$;
create function public.set_group_admin(conversation_id uuid, user_id uuid, make boolean) returns void
language sql security invoker set search_path = '' as $$ select private.set_group_admin($1, $2, $3) $$;
create function public.get_group_members(conversation_id uuid)
returns table (user_id uuid, username text, display_name text, avatar_path text, admin boolean)
language sql stable security invoker set search_path = '' as $$ select * from private.get_group_members($1) $$;
create function public.group_message_info(message_id uuid)
returns table (user_id uuid, display_name text, delivered_at timestamptz, read_at timestamptz)
language sql stable security invoker set search_path = '' as $$ select * from private.group_message_info($1) $$;

-- Grants -----------------------------------------------------------------------------------------------------
revoke execute on function
  private.group_max(), private.group_level(), private.is_active_member(uuid, uuid), private.left_seq(uuid, uuid),
  private.groups_encrypted_only(), private.check_can_add(uuid, uuid), private.name_of(uuid), private.group_notice(uuid, uuid, jsonb),
  private.require_admin(uuid, uuid), private.create_group(uuid, text, uuid[]), private.add_group_members(uuid, uuid[]),
  private.remove_group_member(uuid, uuid), private.leave_group(uuid), private.rename_group(uuid, text),
  private.set_group_admin(uuid, uuid, boolean), private.get_group_members(uuid), private.group_message_info(uuid),
  public.create_group(uuid, text, uuid[]), public.add_group_members(uuid, uuid[]), public.remove_group_member(uuid, uuid),
  public.leave_group(uuid), public.rename_group(uuid, text), public.set_group_admin(uuid, uuid, boolean),
  public.get_group_members(uuid), public.group_message_info(uuid)
from public, anon, authenticated;
grant execute on function
  private.group_max(), private.group_level(), private.is_active_member(uuid, uuid), private.left_seq(uuid, uuid),
  private.create_group(uuid, text, uuid[]), private.add_group_members(uuid, uuid[]),
  private.remove_group_member(uuid, uuid), private.leave_group(uuid), private.rename_group(uuid, text),
  private.set_group_admin(uuid, uuid, boolean), private.get_group_members(uuid), private.group_message_info(uuid),
  public.create_group(uuid, text, uuid[]), public.add_group_members(uuid, uuid[]), public.remove_group_member(uuid, uuid),
  public.leave_group(uuid), public.rename_group(uuid, text), public.set_group_admin(uuid, uuid, boolean),
  public.get_group_members(uuid), public.group_message_info(uuid)
to authenticated;

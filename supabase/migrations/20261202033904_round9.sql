-- Scheduled messages, message info, locations, link previews, clearing and deleting a chat.

alter table private.messages drop constraint messages_type_check;
alter table private.messages add constraint messages_type_check
  check (type in ('text', 'image', 'video', 'file', 'voice', 'call', 'notice', 'location'));
alter table private.messages add column preview jsonb;
alter type public.message_card add attribute preview jsonb;
alter table private.conversation_members add column removed boolean not null default false;

-- When messages reached the other person, and when they read them.
create table private.receipt_log (
  id bigint generated always as identity primary key,
  conversation_id uuid not null references private.conversations (id) on delete cascade,
  user_id uuid not null references auth.users (id) on delete cascade,
  kind text not null check (kind in ('delivered', 'read')),
  up_to bigint not null,
  at timestamptz not null
);
create index receipt_log_lookup on private.receipt_log (conversation_id, user_id, kind, up_to);
create index receipt_log_user on private.receipt_log (user_id);
alter table private.receipt_log enable row level security;

create table private.scheduled_messages (
  id uuid primary key,
  conversation_id uuid not null references private.conversations (id) on delete cascade,
  sender_id uuid not null references auth.users (id) on delete cascade,
  body text not null check (char_length(body) between 1 and 4000),
  reply_to_id uuid,
  send_at timestamptz not null,
  created_at timestamptz not null default now(),
  failed text
);
create index scheduled_due on private.scheduled_messages (send_at) where failed is null;
create index scheduled_mine on private.scheduled_messages (sender_id, conversation_id);
alter table private.scheduled_messages enable row level security;

create or replace function private.card(m private.messages, uid uuid) returns public.message_card
language sql stable security definer set search_path = '' as $$
  select (
    m.id, m.conversation_id, m.seq, m.change_seq, m.sender_id, m.type,
    case when h.hidden then null else m.text end,
    m.reply_to_id, r.sender_id, r.type, case when h.hidden or r.deleted_at is not null or rh.hidden then null else left(coalesce(r.text, case when r.type = 'file' then r.media ->> 'file_name' end), 200) end,
    m.forwarded,
    case when h.hidden then '{}'::jsonb else coalesce((
      select jsonb_object_agg(g.emoji, g.users) from (
        select x.emoji, jsonb_agg(x.user_id order by x.at) as users
        from private.message_reactions x where x.message_id = m.id group by x.emoji) g), '{}'::jsonb) end,
    m.sent_at, m.edited_at, m.deleted_at, h.hidden,
    case when h.hidden then null else m.media end,
    exists (select 1 from private.starred s where s.user_id = uid and s.message_id = m.id),
    m.expires_at,
    case when h.hidden or m.deleted_at is not null then null else m.preview end)::public.message_card
  from (select exists (select 1 from private.hidden_messages y where y.user_id = uid and y.message_id = m.id) as hidden) h
  left join private.messages r on r.id = m.reply_to_id
  left join lateral (
    select exists (select 1 from private.hidden_messages y where y.user_id = uid and y.message_id = r.id) as hidden) rh on true
$$;

create or replace function private.get_inbox() returns setof public.inbox_card
language plpgsql stable security definer set search_path = '' as $$
declare
  uid uuid := private.require_user();
begin
  return query
    select c.id, c.type, c.change_counter,
      p.id, p.username, p.display_name, p.avatar_path,
      coalesce(case when o.accepted then o.last_delivered_seq end, 0), coalesce(case when o.accepted then o.shared_read_seq end, 0),
      l.card,
      (select count(*)::int from (
        select 1 from private.messages u
        where u.conversation_id = c.id and u.seq > me.last_read_seq and u.deleted_at is null
          and u.sender_id is distinct from uid
          and not exists (select 1 from private.hidden_messages h where h.user_id = uid and h.message_id = u.id)
        limit 100) x),
      me.pinned, me.archived, me.muted_until, me.accepted, coalesce(o.accepted, true), me.nickname, c.pinned_message_id, c.disappear_seconds
    from private.conversation_members me
    join private.conversations c on c.id = me.conversation_id
    left join private.conversation_members o on o.conversation_id = c.id and o.user_id <> uid and c.type = 'direct'
    left join public.profiles p on p.id = o.user_id
    left join lateral (
      select to_jsonb(private.card(m, uid)) as card from private.messages m
      where m.conversation_id = c.id
        and not exists (select 1 from private.hidden_messages h where h.user_id = uid and h.message_id = m.id)
      order by m.seq desc limit 1) l on true
    where me.user_id = uid and not me.declined and (c.last_message_at is not null or me.accepted)
      -- A deleted chat comes back with the next message.
      and (not me.removed or l.card is not null);
end $$;

create or replace function private.mark(conversation uuid, up_to bigint, is_read boolean) returns void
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
  -- When it got there, for the sender's message info.
  if after.last_delivered_seq > before.last_delivered_seq then
    insert into private.receipt_log (conversation_id, user_id, kind, up_to, at) values (conversation, uid, 'delivered', after.last_delivered_seq, now());
  end if;
  if after.shared_read_seq > before.shared_read_seq then
    insert into private.receipt_log (conversation_id, user_id, kind, up_to, at) values (conversation, uid, 'read', after.shared_read_seq, now());
  end if;
  if after.accepted and (before.last_delivered_seq <> after.last_delivered_seq or before.shared_read_seq <> after.shared_read_seq) then
    perform private.hint(conversation, 'receipt', 0);
  elsif before.last_read_seq <> after.last_read_seq or before.last_delivered_seq <> after.last_delivered_seq then
    -- Only the reader's own devices need to know.
    perform realtime.send(jsonb_build_object('conversation_id', conversation, 'change_seq', 0), 'receipt', 'user:' || uid, true);
  end if;
end $$;

create or replace function private.can_read_media(object_name text) returns boolean
language sql stable security definer set search_path = '' as $$
  select coalesce(private.is_member(private.media_conversation(object_name), (select auth.uid())), false)
    and (
      (split_part(object_name, '/', 2) = (select auth.uid())::text and not exists (
        select 1 from private.messages s where s.id = split_part(object_name, '/', 3)::uuid and s.media ->> 'once' = 'true'))
      or exists (
        select 1 from private.messages m
        where m.id = split_part(object_name, '/', 3)::uuid
          and m.deleted_at is null
          -- Whoever sent it cannot look again.
          and not (m.media ->> 'once' = 'true' and m.sender_id = (select auth.uid()))
          and (m.media ->> 'path' = object_name or m.media ->> 'thumb_path' = object_name or m.preview ->> 'image_path' = object_name)))
$$;

create or replace function private.files_to_remove(batch int) returns setof text
language sql security definer set search_path = '' as $$
  (select d.path from private.file_deletions d order by d.at limit batch)
  union
  (select o.name from storage.objects o
    where o.bucket_id = 'chat-media' and o.created_at < now() - interval '1 day'
      and not exists (
        select 1 from private.messages m
        where m.media ->> 'path' = o.name or m.media ->> 'thumb_path' = o.name
          or (m.deleted_at is null and m.preview ->> 'image_path' = o.name))
    limit batch)
$$;

create function private.check_location(media jsonb) returns jsonb
language plpgsql immutable set search_path = '' as $$
declare
  lat numeric;
  lng numeric;
  acc numeric;
begin
  begin
    lat := (media ->> 'lat')::numeric;
    lng := (media ->> 'lng')::numeric;
    acc := nullif(media ->> 'accuracy', '')::numeric;
  exception when others then raise exception 'invalid_media';
  end;
  if lat is null or lng is null or lat not between -90 and 90 or lng not between -180 and 180
    or (acc is not null and acc not between 0 and 100000) or char_length(coalesce(media ->> 'address', '')) > 200 then
    raise exception 'invalid_media';
  end if;
  return jsonb_strip_nulls(jsonb_build_object('lat', round(lat, 6), 'lng', round(lng, 6), 'accuracy', round(acc),
    'address', nullif(btrim(media ->> 'address'), '')));
end $$;

create or replace function private.post_message(
  message uuid, conversation uuid, kind text, body text, media jsonb, reply_to uuid, is_forwarded boolean)
returns public.message_card language plpgsql security definer set search_path = '' as $$
declare
  uid uuid := private.require_user();
  saved private.messages;
  checked jsonb;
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

  if kind is null or kind not in ('text', 'image', 'video', 'file', 'voice', 'location') then raise exception 'invalid_message'; end if;
  if char_length(body) > 4000 or (kind = 'text' and char_length(btrim(coalesce(body, ''))) = 0) then
    raise exception 'invalid_text';
  end if;
  perform private.check_can_reach(conversation, uid);
  -- To someone who has not answered: a few words only.
  if not private.all_accepted(conversation) then
    if kind <> 'text' then raise exception 'not_accepted'; end if;
    if (select count(*) from private.messages m where m.conversation_id = conversation and m.sender_id = uid) >= 5 then
      raise exception 'not_accepted';
    end if;
  end if;
  if reply_to is not null and not exists (
      select 1 from private.messages m where m.id = reply_to and m.conversation_id = conversation) then
    raise exception 'invalid_reply';
  end if;
  if kind = 'location' then checked := private.check_location(media);
  elsif kind <> 'text' then checked := private.check_media(conversation, uid, message, kind, media); end if;

  perform pg_advisory_xact_lock(hashtextextended(uid::text || ':send', 0));
  if (select count(*) from private.messages m
      where m.sender_id = uid and m.sent_at > clock_timestamp() - interval '10 seconds') >= 20 then
    raise exception 'rate_limited';
  end if;

  change := private.next_change(conversation);
  insert into private.messages (id, conversation_id, seq, change_seq, sender_id, type, text, media, reply_to_id, forwarded)
    values (message, conversation, change, change, uid, kind,
      case when kind = 'text' then body else nullif(btrim(coalesce(body, '')), '') end,
      checked, reply_to, coalesce(is_forwarded, false))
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

-- Link previews: what the sender's phone found on the page, checked here.
create function private.check_preview(conversation uuid, uid uuid, message uuid, body text, preview jsonb) returns jsonb
language plpgsql stable security definer set search_path = '' as $$
declare
  url text := preview ->> 'url';
  image text := nullif(preview ->> 'image_path', '');
begin
  if preview is null or jsonb_typeof(preview) <> 'object' then return null; end if;
  if url is null or url !~ '^https://' or char_length(url) > 2000 or position(url in coalesce(body, '')) = 0 then return null; end if;
  if image is not null and not (
      image = conversation || '/' || uid || '/' || message || '/preview'
      and exists (select 1 from storage.objects o where o.bucket_id = 'chat-media' and o.name = image
        and o.metadata ->> 'mimetype' in ('image/jpeg', 'image/webp') and (o.metadata ->> 'size')::bigint < 400 * 1024)) then
    image := null;
  end if;
  return jsonb_strip_nulls(jsonb_build_object(
    'url', url,
    'title', nullif(left(btrim(coalesce(preview ->> 'title', '')), 200), ''),
    'description', nullif(left(btrim(coalesce(preview ->> 'description', '')), 300), ''),
    'site', nullif(left(btrim(coalesce(preview ->> 'site', '')), 100), ''),
    'image_path', image));
end $$;

create function private.send_text(message uuid, conversation uuid, body text, reply_to uuid, preview jsonb) returns public.message_card
language plpgsql security definer set search_path = '' as $$
declare
  uid uuid := private.require_user();
  sent public.message_card := private.post_message(message, conversation, 'text', body, null, reply_to, false);
  checked jsonb := private.check_preview(conversation, uid, message, body, preview);
  m private.messages;
begin
  if checked is null then return sent; end if;
  update private.messages x set preview = checked where x.id = message and x.sender_id = uid and x.preview is null returning * into m;
  if not found then return sent; end if;
  return private.card(m, uid);
end $$;

create function private.send_location(message uuid, conversation uuid, place jsonb, reply_to uuid) returns public.message_card
language sql security definer set search_path = '' as $$
  select private.post_message(message, conversation, 'location', null, place, reply_to, false)
$$;

-- Message info: only the sender asks.
create function private.message_info(message uuid) returns table (sent_at timestamptz, delivered_at timestamptz, read_at timestamptz)
language plpgsql stable security definer set search_path = '' as $$
declare
  uid uuid := private.require_user();
  m private.messages := private.require_message(message, uid);
begin
  if m.sender_id is distinct from uid then raise exception 'not_allowed'; end if;
  return query select m.sent_at,
    (select min(l.at) from private.receipt_log l where l.conversation_id = m.conversation_id and l.user_id <> uid and l.kind = 'delivered' and l.up_to >= m.seq),
    (select min(l.at) from private.receipt_log l where l.conversation_id = m.conversation_id and l.user_id <> uid and l.kind = 'read' and l.up_to >= m.seq);
end $$;

-- Scheduled messages ------------------------------------------------------------------------------------
create function private.schedule_message(message uuid, conversation uuid, body text, send_at timestamptz, reply_to uuid)
returns void language plpgsql security definer set search_path = '' as $$
declare
  uid uuid := private.require_user();
begin
  if message is null or not private.is_member(conversation, uid) then raise exception 'not_found'; end if;
  perform private.check_can_reach(conversation, uid);
  if not private.all_accepted(conversation) then raise exception 'not_accepted'; end if;
  if char_length(btrim(coalesce(body, ''))) = 0 or char_length(body) > 4000 then raise exception 'invalid_text'; end if;
  if send_at is null or send_at < now() + interval '30 seconds' or send_at > now() + interval '1 year' then raise exception 'invalid_time'; end if;
  if (select count(*) from private.scheduled_messages s where s.sender_id = uid and s.failed is null) >= 100 then raise exception 'rate_limited'; end if;
  if exists (select 1 from private.messages m where m.id = message) then raise exception 'invalid_message'; end if;
  insert into private.scheduled_messages (id, conversation_id, sender_id, body, reply_to_id, send_at)
    values (message, conversation, uid, body, reply_to, send_at)
    on conflict (id) do update set body = excluded.body, send_at = excluded.send_at
      where private.scheduled_messages.sender_id = uid;
end $$;

create function private.cancel_scheduled(message uuid) returns void
language plpgsql security definer set search_path = '' as $$
declare
  uid uuid := private.require_user();
begin
  delete from private.scheduled_messages s where s.id = message and s.sender_id = uid;
end $$;

create function private.list_scheduled(conversation uuid)
returns table (id uuid, body text, send_at timestamptz, failed text)
language plpgsql stable security definer set search_path = '' as $$
declare
  uid uuid := private.require_user();
begin
  return query select s.id, s.body, s.send_at, s.failed from private.scheduled_messages s
    where s.sender_id = uid and s.conversation_id = conversation order by s.send_at;
end $$;

-- Each minute: what is due goes out as if its sender had pressed send.
create function private.send_due() returns int
language plpgsql security definer set search_path = '' as $$
declare
  r private.scheduled_messages;
  sent int := 0;
begin
  for r in select s.* from private.scheduled_messages s where s.send_at <= now() and s.failed is null
      order by s.send_at limit 200 for update skip locked loop
    begin
      perform set_config('request.jwt.claims', json_build_object('sub', r.sender_id, 'role', 'authenticated')::text, true);
      perform private.post_message(r.id, r.conversation_id, 'text', r.body, null,
        case when exists (select 1 from private.messages m where m.id = r.reply_to_id and m.conversation_id = r.conversation_id) then r.reply_to_id end, false);
      delete from private.scheduled_messages s where s.id = r.id;
      sent := sent + 1;
    exception when others then
      update private.scheduled_messages s set failed = left(sqlerrm, 100) where s.id = r.id;
    end;
  end loop;
  perform set_config('request.jwt.claims', '', true);
  return sent;
end $$;
select cron.schedule('send-scheduled', '* * * * *', $$ select private.send_due() $$);
select cron.schedule('receipt-log-cleanup', '23 4 * * *', $$ delete from private.receipt_log where at < now() - interval '120 days' $$);

-- Clearing and deleting a chat, for me only ----------------------------------------------------------------
create function private.clear_chat(conversation uuid, remove boolean) returns void
language plpgsql security definer set search_path = '' as $$
declare
  uid uuid := private.require_user();
  change bigint;
begin
  if not private.is_member(conversation, uid) then raise exception 'not_found'; end if;
  insert into private.hidden_messages (user_id, message_id)
    select uid, m.id from private.messages m where m.conversation_id = conversation
    on conflict do nothing;
  delete from private.starred s using private.messages m where s.user_id = uid and s.message_id = m.id and m.conversation_id = conversation;
  change := private.next_change(conversation);
  update private.messages m set change_seq = change where m.conversation_id = conversation;
  update private.conversation_members me set removed = coalesce(remove, false), pinned = case when remove then false else me.pinned end
    where me.conversation_id = conversation and me.user_id = uid;
  perform realtime.send(jsonb_build_object('conversation_id', conversation, 'change_seq', change), 'message', 'user:' || uid, true);
end $$;

-- A new message brings a deleted chat back.
create function private.restore_removed() returns trigger
language plpgsql security definer set search_path = '' as $$
begin
  update private.conversation_members me set removed = false where me.conversation_id = new.conversation_id and me.removed;
  return null;
end $$;
create trigger restore_removed after insert on private.messages for each row execute function private.restore_removed();

create function public.send_text(message_id uuid, conversation_id uuid, body text, reply_to_id uuid default null, preview jsonb default null)
returns setof public.message_card language sql security invoker set search_path = '' as $$ select * from private.send_text($1, $2, $3, $4, $5) $$;
create function public.send_location(message_id uuid, conversation_id uuid, place jsonb, reply_to_id uuid default null)
returns setof public.message_card language sql security invoker set search_path = '' as $$ select * from private.send_location($1, $2, $3, $4) $$;
create function public.message_info(message_id uuid) returns table (sent_at timestamptz, delivered_at timestamptz, read_at timestamptz)
language sql security invoker set search_path = '' as $$ select * from private.message_info($1) $$;
create function public.schedule_message(message_id uuid, conversation_id uuid, body text, send_at timestamptz, reply_to_id uuid default null)
returns void language sql security invoker set search_path = '' as $$ select private.schedule_message($1, $2, $3, $4, $5) $$;
create function public.cancel_scheduled(message_id uuid) returns void
language sql security invoker set search_path = '' as $$ select private.cancel_scheduled($1) $$;
create function public.list_scheduled(conversation_id uuid) returns table (id uuid, body text, send_at timestamptz, failed text)
language sql security invoker set search_path = '' as $$ select * from private.list_scheduled($1) $$;
create function public.clear_chat(conversation_id uuid, remove boolean default false) returns void
language sql security invoker set search_path = '' as $$ select private.clear_chat($1, $2) $$;

revoke execute on function
  private.check_location(jsonb), private.check_preview(uuid, uuid, uuid, text, jsonb), private.send_text(uuid, uuid, text, uuid, jsonb),
  private.send_location(uuid, uuid, jsonb, uuid), private.message_info(uuid), private.schedule_message(uuid, uuid, text, timestamptz, uuid),
  private.cancel_scheduled(uuid), private.list_scheduled(uuid), private.send_due(), private.clear_chat(uuid, boolean), private.restore_removed(),
  public.send_text(uuid, uuid, text, uuid, jsonb), public.send_location(uuid, uuid, jsonb, uuid), public.message_info(uuid),
  public.schedule_message(uuid, uuid, text, timestamptz, uuid), public.cancel_scheduled(uuid), public.list_scheduled(uuid),
  public.clear_chat(uuid, boolean)
from public, anon, authenticated;
grant execute on function
  private.send_text(uuid, uuid, text, uuid, jsonb), private.send_location(uuid, uuid, jsonb, uuid), private.message_info(uuid),
  private.schedule_message(uuid, uuid, text, timestamptz, uuid), private.cancel_scheduled(uuid), private.list_scheduled(uuid),
  private.clear_chat(uuid, boolean),
  public.send_text(uuid, uuid, text, uuid, jsonb), public.send_location(uuid, uuid, jsonb, uuid), public.message_info(uuid),
  public.schedule_message(uuid, uuid, text, timestamptz, uuid), public.cancel_scheduled(uuid), public.list_scheduled(uuid),
  public.clear_chat(uuid, boolean)
to authenticated;

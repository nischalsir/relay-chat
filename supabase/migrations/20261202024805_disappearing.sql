-- Disappearing messages: 24 hours, 7 days or 90 days, set per chat by either person.

alter table private.conversations add column disappear_seconds int
  check (disappear_seconds in (86400, 604800, 7776000));
alter table private.messages add column expires_at timestamptz;
create index messages_expiring on private.messages (expires_at) where expires_at is not null and deleted_at is null;
alter table private.messages drop constraint messages_type_check;
alter table private.messages add constraint messages_type_check
  check (type in ('text', 'image', 'video', 'file', 'voice', 'call', 'notice'));
alter table private.messages drop constraint messages_media_check;
alter table private.messages add constraint messages_media_check check (
  (type in ('text', 'notice') and media is null) or (type not in ('text', 'notice') and (media is not null or deleted_at is not null)));
alter type public.message_card add attribute expires_at timestamptz;
alter type public.inbox_card add attribute disappear_seconds int;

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
    m.expires_at)::public.message_card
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
    where me.user_id = uid and not me.declined and (c.last_message_at is not null or me.accepted);
end $$;

create or replace function private.queue_message_push() returns trigger
language plpgsql security definer set search_path = '' as $$
declare
  sender public.profiles;
begin
  select p.* into sender from public.profiles p where p.id = new.sender_id;
  insert into private.push_outbox (kind, recipient_id, payload, dedupe_key)
    select 'message', m.user_id, jsonb_build_object(
        'conversationId', new.conversation_id, 'messageId', new.id, 'seq', new.seq::text, 'senderId', new.sender_id,
        'senderName', coalesce(m.nickname, nullif(sender.display_name, ''), sender.username, ''), 'type', case when s.show_preview and m.accepted then case when new.media ->> 'once' = 'true' then 'once'
            when new.media ->> 'sticker' = 'true' then 'sticker' else new.type end else '' end,
        'request', (not m.accepted)::text, 'senderAvatar', coalesce(sender.avatar_path, ''),
        'preview', case when s.show_preview and m.accepted and new.media ->> 'once' is distinct from 'true' then left(coalesce(new.text, case when new.type = 'file' then new.media ->> 'file_name' end, ''), 300) else '' end,
        'sentAt', (extract(epoch from new.sent_at) * 1000)::bigint::text),
      'message:' || new.id || ':' || m.user_id
    from private.conversation_members m
    join public.user_settings s on s.user_id = m.user_id
    where m.conversation_id = new.conversation_id and m.user_id is distinct from new.sender_id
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

-- Every new message takes the chat's setting at the time it is sent.
create function private.stamp_expiry() returns trigger
language plpgsql security definer set search_path = '' as $$
begin
  if new.type <> 'notice' then
    new.expires_at := new.sent_at + make_interval(secs => (
      select c.disappear_seconds from private.conversations c where c.id = new.conversation_id));
  end if;
  return new;
end $$;
create trigger stamp_expiry before insert on private.messages for each row execute function private.stamp_expiry();

create function private.set_disappearing(conversation uuid, seconds int) returns void
language plpgsql security definer set search_path = '' as $$
declare
  uid uuid := private.require_user();
  change bigint;
begin
  if not private.is_member(conversation, uid) then raise exception 'not_found'; end if;
  perform private.check_can_reach(conversation, uid);
  if seconds is not null and seconds not in (86400, 604800, 7776000) then raise exception 'invalid_setting'; end if;
  perform private.check_rate(uid, 'set_disappearing', 20, interval '1 hour');
  if (select c.disappear_seconds from private.conversations c where c.id = conversation) is not distinct from seconds then return; end if;
  update private.conversations c set disappear_seconds = seconds where c.id = conversation;
  change := private.next_change(conversation);
  insert into private.messages (id, conversation_id, seq, change_seq, sender_id, type, text)
    values (gen_random_uuid(), conversation, change, change, uid, 'notice', 'disappear:' || coalesce(seconds, 0));
  update private.conversations c set last_message_at = now() where c.id = conversation;
  perform private.hint(conversation, 'message', change);
end $$;

-- Expired messages go the way of unsent ones: text gone, files removed, both phones told.
create function private.expire_messages() returns int
language plpgsql security definer set search_path = '' as $$
declare
  r record;
  change bigint;
  done int := 0;
  touched jsonb := '{}';
begin
  for r in select m.id, m.conversation_id from private.messages m
      where m.expires_at < now() and m.deleted_at is null
      order by m.expires_at limit 2000 loop
    change := private.next_change(r.conversation_id);
    delete from private.message_reactions x where x.message_id = r.id;
    update private.messages x
      set text = null, reply_to_id = null, forwarded = false, edited_at = null,
          deleted_at = clock_timestamp(), change_seq = change
      where x.id = r.id;
    update private.messages x set change_seq = change where x.reply_to_id = r.id;
    touched := touched || jsonb_build_object(r.conversation_id::text, change);
    done := done + 1;
  end loop;
  for r in select key, value from jsonb_each_text(touched) loop
    perform private.hint(r.key::uuid, 'message', r.value::bigint);
  end loop;
  return done;
end $$;
select cron.schedule('expire-messages', '*/5 * * * *', $$ select private.expire_messages() $$);

create function public.set_disappearing(conversation_id uuid, seconds int) returns void
language sql security invoker set search_path = '' as $$ select private.set_disappearing($1, $2) $$;

revoke execute on function private.stamp_expiry(), private.set_disappearing(uuid, int), private.expire_messages(),
  public.set_disappearing(uuid, int) from public, anon, authenticated;
grant execute on function private.set_disappearing(uuid, int), public.set_disappearing(uuid, int) to authenticated;

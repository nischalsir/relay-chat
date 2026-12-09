-- Relay v45: Friend push notification reliability + server-persisted chat pin order

-- 1. Friend push notifications --------------------------------------------------------------------
-- Shorten dedupe bucket from 1 hour to 10 seconds so re-sent requests or confirmations are not
-- silently dropped for an hour.
create or replace function private.queue_friend_push(who uuid, whom uuid, what text) returns void
language plpgsql security definer set search_path = '' as $$
declare
  sender public.profiles;
begin
  select p.* into sender from public.profiles p where p.id = who;
  insert into private.push_outbox (kind, recipient_id, payload, dedupe_key)
    select 'friend', whom, jsonb_build_object(
        'what', what, 'senderId', who, 'senderName', coalesce(nullif(sender.display_name, ''), sender.username, ''),
        'senderAvatar', coalesce(sender.avatar_path, '')),
      'friend:' || what || ':' || who || ':' || whom || ':' || (extract(epoch from now()) / 10)::bigint
    from public.user_settings s
    where s.user_id = whom and s.notify_messages
      and exists (select 1 from private.devices d where d.user_id = whom)
    on conflict (dedupe_key) do nothing;
end $$;

-- Accepting a message request also makes the two friends and sends an accepted push notification
-- if they were not already friends.
create or replace function private.accept_request(conversation uuid) returns void
language plpgsql security definer set search_path = '' as $$
declare
  uid uuid := private.require_user();
  other uuid := private.other_member(conversation, uid);
  was_friend boolean := false;
begin
  if other is not null and private.is_blocked_between(uid, other) then
    raise exception 'blocked';
  end if;
  update private.conversation_members m set accepted = true, declined = false
    where m.conversation_id = conversation and m.user_id = uid;
  if not found then raise exception 'not_found'; end if;
  if other is not null then
    was_friend := private.are_friends(uid, other);
    perform private.befriend(uid, other);
    if not was_friend then
      perform private.queue_friend_push(uid, other, 'accepted');
    end if;
  else
    perform private.hint(conversation, 'receipt', 0);
  end if;
end $$;

-- 2. Server-persisted pinned_at timestamp so pinned chat order stays locked -----------------------
alter table private.conversation_members
  add column if not exists pinned_at timestamptz;

-- Backfill existing pinned chats using their current last_message_at/created_at so their current
-- pinned positions immediately stay locked instead of jumping when new messages arrive.
update private.conversation_members m
set pinned_at = coalesce(c.last_message_at, c.created_at, now())
from private.conversations c
where c.id = m.conversation_id
  and m.pinned = true
  and m.pinned_at is null;

-- Expose pinned_at on public.inbox_card (backwards-compatible additive attribute).
do $$
begin
  if not exists (
    select 1 from pg_attribute a
    join pg_type t on t.typrelid = a.attrelid
    join pg_namespace n on n.oid = t.typnamespace
    where n.nspname = 'public' and t.typname = 'inbox_card' and a.attname = 'pinned_at' and not a.attisdropped
  ) then
    alter type public.inbox_card add attribute pinned_at timestamptz;
  end if;
end $$;

create or replace function private.inbox_of(uid uuid, story boolean)
returns setof public.inbox_card
language sql
stable
security definer
set search_path to ''
as $function$
    select c.id,
      case when c.close_story_of is not null then 'story' else c.type end,
      c.change_counter,
      p.id, p.username, p.display_name, p.avatar_path,
      case when c.type <> 'direct' then coalesce(g.delivered, 0) else coalesce(case when o.accepted then o.last_delivered_seq end, 0) end,
      case when c.type <> 'direct' then coalesce(g.seen, 0) else coalesce(case when o.accepted then o.shared_read_seq end, 0) end,
      l.card,
      (select count(*)::int from (
        select 1 from private.messages u
        where u.conversation_id = c.id and u.seq > me.last_read_seq and u.deleted_at is null
          and u.seq <= coalesce(me.left_seq, u.seq)
          and u.sender_id is distinct from uid
          and not exists (select 1 from private.hidden_messages h where h.user_id = uid and h.message_id = u.id)
        limit 100) x),
      me.pinned, me.archived, me.muted_until, me.accepted, coalesce(o.accepted, true), me.nickname, c.pinned_message_id, c.disappear_seconds,
      case when c.close_story_of is not null then 'close_friends' else c.title end,
      case when c.type = 'group' or c.story_of = uid or c.close_story_of = uid then (select array_agg(a.user_id order by a.joined_at, a.user_id)
        from private.conversation_members a where a.conversation_id = c.id and a.left_seq is null and not a.declined) end,
      me.admin, me.left_seq is not null,
      me.pinned_at
    from private.conversation_members me
    join private.conversations c on c.id = me.conversation_id
    left join private.conversation_members o on o.conversation_id = c.id and o.user_id <> uid and c.type = 'direct'
    left join public.profiles p on p.id = coalesce(o.user_id, c.story_of, c.close_story_of)
    left join lateral (
      select min(x.last_delivered_seq) delivered, min(x.shared_read_seq) seen from private.conversation_members x
      where c.type = 'group' and c.close_story_of is null and x.conversation_id = c.id and x.user_id <> uid and x.left_seq is null) g on true
    left join lateral (
      select to_jsonb(private.card(m, uid)) as card from private.messages m
      where m.conversation_id = c.id and m.seq <= coalesce(me.left_seq, m.seq)
        and not exists (select 1 from private.hidden_messages h where h.user_id = uid and h.message_id = m.id)
      order by m.seq desc limit 1) l on true
    where me.user_id = uid and not me.declined
      and (c.type = 'story' or c.close_story_of is not null) = story
      and (
        c.close_story_of is null
        or c.close_story_of = uid
        or (
          not private.is_blocked_between(uid, c.close_story_of)
          and private.are_friends(uid, c.close_story_of)
          and exists (select 1 from private.close_friends cf where cf.user_id = c.close_story_of and cf.friend_id = uid)
        )
      )
      and (story or c.last_message_at is not null or me.accepted)
      and (story or not me.removed or l.card is not null)
$function$;

create or replace function private.set_conversation_state(conversation uuid, pin boolean, archive boolean, mute_until timestamptz)
returns void language plpgsql security definer set search_path = '' as $$
declare
  uid uuid := private.require_user();
begin
  update private.conversation_members m
    set pinned = coalesce(pin, m.pinned),
        pinned_at = case
          when pin is true and not m.pinned then now()
          when pin is true and m.pinned_at is null then now()
          when pin is false then null
          else m.pinned_at
        end,
        archived = coalesce(archive, m.archived),
        muted_until = mute_until
    where m.conversation_id = conversation and m.user_id = uid;
  if not found then raise exception 'not_found'; end if;
end $$;


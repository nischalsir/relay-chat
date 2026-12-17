-- Relay v83: comprehensive SQL security, privacy, and data-integrity fixes.
--
-- Covers audit items:
-- - #12: Fix Close Friends list leak in inbox_of() and get_group_members()
-- - #13: Restore relay.keep_from_device guard in envelope_from_sender() and clear from_user in edit_encrypted()
-- - #14: Restrict E2E resend authority to m.sender_id's own devices to prevent third-party group message forgery
-- - #15 & #41: Block channel/story gifting & follower enumeration in send_star_gift_v2(), return conversationId in
--              verify_star_gifts(), and block channel/story Realtime broadcast hijack in may_send() / may_receive()
-- - #16: Rate-limit relay_phone_reply() identically to set_my_phone()
-- - #19 & #49: Raise relay_poke_ai() pg_net timeout to 55s and support dedicated relay_ai_secret Vault key
-- - #36: Restore show_preview redaction, dm_muted check, and empty-DM fallback in queue_story_reaction_push()
-- - #37: Exempt channels and saved messages from 30-day expire_files() purge
-- - #38: Prevent deleted left groups from zombie-reappearing in restore_removed()
-- - #39: Prevent channel followers from rewriting shared change_seq in clear_chat(), hide_message(), set_star()
-- - #40: Re-verify reachability and non-deletion in live_move(); check not declined in live_positions()
-- - #42: Rate-limit and bound device_check() (max 25 trusted devices) and mark_gift_viewed() (verify tx_id exists)
-- - #43: Cascade-delete Saved Messages conversations when a user deletes their account + clean existing orphans
-- - #63: Preserve album metadata in check_media() for unencrypted media
-- - Low SQL: Lock group_calls FOR UPDATE before group_call_tidy in join_group_call(), schedule tidy-group-calls cron,
--            filter active members in send_due(), require all_accepted in set_disappearing(), filter get_starred(),
--            and add index on live_locations(ends_at).

-- #12: Close Friends list privacy in inbox_of & get_group_members --------------------------------------------------
create or replace function private.inbox_of(uid uuid, story boolean, with_channels boolean)
 returns setof public.inbox_card
 language sql
 stable security definer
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
      case when (c.type = 'group' and c.close_story_of is null) or c.story_of = uid or c.close_story_of = uid then (
        select array_agg(a.user_id order by a.joined_at, a.user_id)
        from private.conversation_members a
        where a.conversation_id = c.id and a.left_seq is null and not a.declined
      ) end,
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
      and (with_channels or c.type not in ('channel', 'saved'))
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

create or replace function private.get_group_members(conversation uuid)
returns table (user_id uuid, username text, display_name text, avatar_path text, admin boolean)
language plpgsql stable security definer set search_path = '' as $$
declare
  uid uuid := private.require_user();
begin
  if not exists (
    select 1 from private.conversations c
    where c.id = conversation and c.type = 'group' and c.close_story_of is null
  ) or not private.is_active_member(conversation, uid) then
    raise exception 'not_found';
  end if;
  return query select m.user_id, p.username, p.display_name, p.avatar_path, m.admin
    from private.conversation_members m join public.profiles p on p.id = m.user_id
    where m.conversation_id = conversation and m.left_seq is null and not m.declined
    order by m.admin desc, m.joined_at, m.user_id;
end $$;

-- #13: E2E secondary-device edit decryption regression -------------------------------------------------------------
create or replace function private.envelope_from_sender() returns trigger
language plpgsql set search_path = '' as $$
begin
  if current_setting('relay.keep_from_device', true) = 'on' then
    return new;
  end if;
  if new.body is distinct from old.body
     and new.from_device is not distinct from old.from_device
     and new.from_user is not distinct from old.from_user then
    new.from_device := null;
    new.from_user := null;
  end if;
  return new;
end $$;

create or replace function private.edit_encrypted(message uuid, device integer, envelopes jsonb)
 returns public.message_card
 language plpgsql security definer set search_path = ''
as $function$
declare
  uid uuid := private.require_user();
  m private.messages := private.require_message(message, uid);
  change bigint;
  editor_from int;
begin
  if m.sender_id is distinct from uid then raise exception 'not_allowed'; end if;
  perform private.check_can_reach(m.conversation_id, uid);
  perform private.check_envelopes(m.conversation_id, uid, device, envelopes);
  change := private.next_change(m.conversation_id);
  update private.messages x set edited_at = clock_timestamp(), change_seq = change
    where x.id = message and x.deleted_at is null and x.type = 'encrypted' and x.sent_at > now() - private.edit_window(uid)
    returning * into m;
  if not found then raise exception 'not_allowed'; end if;
  editor_from := nullif(device, m.sender_device);
  perform set_config('relay.keep_from_device', 'on', true);
  insert into private.message_envelopes (message_id, user_id, device_id, kind, body, from_device, from_user)
    select message, (e ->> 'user')::uuid, (e ->> 'device')::int, (e ->> 'kind')::smallint, e ->> 'body', editor_from, null
    from jsonb_array_elements(envelopes) e
    on conflict (message_id, user_id, device_id) do update
      set kind = excluded.kind, body = excluded.body, from_device = excluded.from_device, from_user = null;
  perform set_config('relay.keep_from_device', 'off', true);
  perform private.hint(m.conversation_id, 'message', change);
  return private.card(m, uid);
end $function$;

-- #14: Third-party resend forgery is blocked in v79 (e2e_asked / e2e_send_again): someone else's message is only
-- re-sent to the asking account's own phones. e2e_had_message keeps v79's rule so your other phone can still help.

-- #15 & #41: Gift channel/story block, conversationId verification, Realtime broadcast scoping ---------------------
create or replace function private.send_star_gift_v2(
  p_recipient uuid,
  p_gift_id text,
  p_quantity integer,
  p_conversation uuid,
  p_note text,
  p_tx_id uuid
)
returns jsonb
language plpgsql
security definer
set search_path to ''
as $function$
declare
  uid uuid := private.require_user();
  g private.gift_catalog;
  sender_w private.star_wallets;
  recip_w private.star_wallets;
  sender_prof public.profiles;
  existing private.star_transactions;
  clean_note text := nullif(left(btrim(coalesce(p_note, '')), 120), '');
  qty integer := coalesce(p_quantity, 1);
  total bigint;
  bonus_used bigint;
  new_sender_bal bigint;
  new_recip_bal bigint;
  group_ref uuid := gen_random_uuid();
begin
  if p_recipient is null or p_gift_id is null or p_conversation is null or p_tx_id is null then
    raise exception 'invalid_input';
  end if;
  if qty < 1 or qty > 99 then
    raise exception 'invalid_quantity';
  end if;
  if p_recipient = uid or p_recipient = private.relay_id() then
    raise exception 'not_allowed';
  end if;
  if private.is_blocked_between(uid, p_recipient) then
    raise exception 'blocked';
  end if;
  -- Gifts are allowed only in direct chats and real groups (never channels, stories, or saved chats).
  if not exists (
    select 1
    from private.conversations c
    join private.conversation_members m1 on m1.conversation_id = c.id and m1.user_id = uid
    join private.conversation_members m2 on m2.conversation_id = c.id and m2.user_id = p_recipient
    where c.id = p_conversation
      and c.type in ('direct', 'group')
      and c.close_story_of is null
      and m1.left_seq is null and m2.left_seq is null
      and not m1.declined and not m2.declined
  ) then
    raise exception 'not_allowed';
  end if;

  select * into g from private.gift_catalog where id = p_gift_id and active;
  if g.id is null then raise exception 'invalid_gift'; end if;
  total := g.stars * qty;

  insert into private.star_wallets (user_id) values (uid), (p_recipient) on conflict (user_id) do nothing;

  perform 1 from private.star_wallets where user_id in (uid, p_recipient) order by user_id asc for update;
  select * into sender_w from private.star_wallets where user_id = uid;
  select * into recip_w from private.star_wallets where user_id = p_recipient;

  select * into existing from private.star_transactions where user_id = uid and client_tx_id = p_tx_id;
  if existing.id is not null then
    if existing.kind <> 'gift_sent'
        or existing.counterparty_id is distinct from p_recipient
        or existing.conversation_id is distinct from p_conversation
        or existing.gift_id is distinct from g.id
        or existing.quantity is distinct from qty then
      raise exception 'invalid_input';
    end if;
    return jsonb_build_object(
      'txId', coalesce(existing.ref_id, existing.id),
      'giftId', existing.gift_id,
      'giftName', coalesce(existing.gift_name, g.name),
      'giftEmoji', coalesce(existing.gift_emoji, g.emoji),
      'quantity', existing.quantity,
      'unitStars', abs(existing.delta) / greatest(existing.quantity, 1),
      'stars', abs(existing.delta),
      'accentHex', g.accent_hex,
      'tier', g.tier,
      'category', g.category,
      'animation', g.animation,
      'balance', sender_w.balance
    );
  end if;

  perform private.check_rate(uid, 'star_gift', 30, interval '1 hour');

  if sender_w.last_debit_at is not null and now() - sender_w.last_debit_at < interval '2 seconds' then
    raise exception 'slow_down';
  end if;

  if sender_w.balance < total then
    raise exception 'insufficient_stars';
  end if;

  bonus_used := least(sender_w.bonus_balance, total);
  new_sender_bal := sender_w.balance - total;
  new_recip_bal := recip_w.balance + total;
  if new_sender_bal < 0 then
    raise exception 'insufficient_stars';
  end if;

  update private.star_wallets
     set balance = new_sender_bal,
         bonus_balance = greatest(bonus_balance - bonus_used, 0),
         total_spent = total_spent + total,
         last_debit_at = now(),
         updated_at = now()
   where user_id = uid;

  update private.star_wallets
     set balance = new_recip_bal,
         bonus_balance = bonus_balance + bonus_used,
         total_earned = total_earned + total,
         updated_at = now()
   where user_id = p_recipient;

  insert into private.star_transactions (
    user_id, counterparty_id, kind, delta, balance_after, gift_id, gift_name, gift_emoji, note, ref_id, client_tx_id, quantity,
    conversation_id
  ) values (
    uid, p_recipient, 'gift_sent', -total, new_sender_bal, g.id, g.name, g.emoji, clean_note, group_ref, p_tx_id, qty,
    p_conversation
  );

  insert into private.star_transactions (
    user_id, counterparty_id, kind, delta, balance_after, gift_id, gift_name, gift_emoji, note, ref_id, quantity,
    conversation_id
  ) values (
    p_recipient, uid, 'gift_received', total, new_recip_bal, g.id, g.name, g.emoji, clean_note, group_ref, qty,
    p_conversation
  );

  select p.* into sender_prof from public.profiles p where p.id = uid;
  perform private.queue_alert_push(
    p_recipient,
    'wallet',
    'star_gift',
    coalesce(nullif(sender_prof.display_name, ''), '@' || coalesce(sender_prof.username, 'A friend')) || ' sent you a gift',
    coalesce(g.emoji, '🎁') || ' ' || g.name
      || case when qty > 1 then ' ×' || qty::text else '' end
      || ' · ' || total::text
      || case when total = 1 then ' Star' else ' Stars' end || ' added to your wallet'
      || case when clean_note is not null then ' · "' || clean_note || '"' else '' end,
    'conversation',
    'star_gift:' || group_ref::text,
    p_conversation,
    sender_prof.avatar_path
  );

  return jsonb_build_object(
    'txId', group_ref,
    'giftId', g.id,
    'giftName', g.name,
    'giftEmoji', g.emoji,
    'quantity', qty,
    'unitStars', g.stars,
    'stars', total,
    'accentHex', g.accent_hex,
    'tier', g.tier,
    'category', g.category,
    'animation', g.animation,
    'balance', new_sender_bal
  );
end $function$;

create or replace function private.verify_star_gifts(p_tx_ids uuid[])
returns jsonb
language plpgsql
stable
security definer
set search_path to ''
as $function$
declare
  uid uuid := private.require_user();
begin
  if p_tx_ids is null or cardinality(p_tx_ids) = 0 then
    return '[]'::jsonb;
  end if;
  if cardinality(p_tx_ids) > 100 then
    raise exception 'invalid_input';
  end if;
  return coalesce((
    select jsonb_agg(jsonb_build_object(
      'txId', x.ref_id,
      'conversationId', x.conversation_id,
      'senderId', x.sender_id,
      'recipientId', x.recipient_id,
      'giftId', x.gift_id,
      'quantity', x.quantity,
      'stars', x.stars,
      'createdAt', x.created_at
    ))
    from (
      select distinct on (t.ref_id)
        t.ref_id,
        t.conversation_id,
        case when t.kind = 'gift_sent' then t.user_id else t.counterparty_id end as sender_id,
        case when t.kind = 'gift_sent' then t.counterparty_id else t.user_id end as recipient_id,
        t.gift_id, t.quantity, abs(t.delta) as stars, t.created_at
      from private.star_transactions t
      where t.ref_id = any (p_tx_ids)
        and t.kind in ('gift_sent', 'gift_received')
        and (
          t.user_id = uid
          or (t.kind = 'gift_sent' and t.conversation_id is not null and exists (
            select 1
            from private.conversations c
            join private.conversation_members m on m.conversation_id = c.id
            where c.id = t.conversation_id
              and c.type in ('direct', 'group')
              and c.close_story_of is null
              and m.user_id = uid
              and m.left_seq is null
              and not m.declined
          ))
        )
      order by t.ref_id
    ) x
  ), '[]'::jsonb);
end $function$;

create or replace function private.may_send(topic text, extension text) returns boolean
language sql stable security definer set search_path = '' as $$
  select coalesce(case extension
    when 'broadcast' then
      exists (
        select 1
        from private.conversations c
        join private.conversation_members m on m.conversation_id = c.id
        where c.id = private.topic_id(topic, 'conversation')
          and c.type in ('direct', 'group')
          and c.close_story_of is null
          and m.user_id = (select auth.uid())
          and m.left_seq is null
          and not m.declined
      )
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
      or exists (
        select 1
        from private.conversations c
        join private.conversation_members m on m.conversation_id = c.id
        where c.id = private.topic_id(topic, 'conversation')
          and c.type in ('direct', 'group')
          and c.close_story_of is null
          and m.user_id = (select auth.uid())
          and m.left_seq is null
          and not m.declined
      )
    when 'presence' then
      private.topic_id(topic, 'presence') = (select auth.uid())
      or private.can_see_presence((select auth.uid()), private.topic_id(topic, 'presence'))
  end, false)
$$;

-- #16: Rate-limit relay_phone_reply identically to set_my_phone ----------------------------------------------------
create or replace function private.relay_phone_reply(uid uuid, words text) returns boolean
language plpgsql security definer set search_path = '' as $$
declare
  raw text := regexp_replace(trim(coalesce(words, '')), '[\s().\-]', '', 'g');
  saved text;
begin
  if raw !~ '^(\+|00)?[0-9]{6,15}$' then return false; end if;
  if raw !~ '^(\+|00)' then
    if not exists (select 1 from private.phone_asks a where a.user_id = uid)
        or exists (select 1 from private.phone_numbers n where n.user_id = uid) then
      return false;
    end if;
    perform private.relay_say(uid,
      'Please send your number again starting with your country code, like +977 9812345678.',
      jsonb_build_object('k', 'phone_ask'));
    return true;
  end if;
  begin
    perform private.check_rate(uid, 'set_phone', 10, interval '1 day');
    saved := private.save_phone(uid, raw, null);
  exception
    when others then
      perform private.relay_say(uid,
        case
          when sqlerrm = 'rate_limited'
            then 'You''ve tried updating your phone number too many times today. Please try again tomorrow.'
          when sqlerrm = 'phone_taken'
            then 'Couldn''t add that phone number right now. Please check it or try another number in Settings, Account.'
          else 'That doesn''t look like a full phone number. Please send it starting with your country code, like +977 9812345678.'
        end,
        jsonb_build_object('k', case when sqlerrm in ('phone_taken', 'rate_limited') then 'system' else 'phone_ask' end));
      return true;
  end;
  perform private.relay_say(uid,
    'Saved ' || saved || '. Friends who have this number in their contacts can now find you on Relay. '
      || 'You can change it any time in Settings, Account.',
    jsonb_build_object('k', 'phone_saved'));
  return true;
end $$;

-- #19 & #49: Raise relay_poke_ai pg_net timeout to 55s & support dedicated relay_ai_secret -------------------------
create or replace function private.relay_poke_ai(uid uuid, words text) returns boolean
language plpgsql security definer set search_path = '' as $$
declare
  ai_url text := (select s.decrypted_secret from vault.decrypted_secrets s where s.name = 'relay_ai_url');
  push_url text;
  secret text := coalesce(
    (select s.decrypted_secret from vault.decrypted_secrets s where s.name = 'relay_ai_secret'),
    (select s.decrypted_secret from vault.decrypted_secrets s where s.name = 'push_hook_secret')
  );
begin
  if secret is null then return false; end if;
  if ai_url is null then
    select s.decrypted_secret into push_url from vault.decrypted_secrets s where s.name = 'push_url';
    if push_url is null then return false; end if;
    ai_url := regexp_replace(push_url, '/push-dispatch/?$', '/relay-ai');
  end if;
  perform net.http_post(
    url := ai_url,
    body := jsonb_build_object(
      'user_id', uid,
      'text', left(coalesce(words, ''), 2000)
    ),
    headers := jsonb_build_object(
      'content-type', 'application/json',
      'x-hook-secret', secret
    ),
    timeout_milliseconds := 55000
  );
  return true;
exception when others then
  raise warning 'relay_poke_ai failed: %', sqlerrm;
  return false;
end $$;

-- #36: Restore show_preview redaction, dm_muted check, and empty-DM fallback in queue_story_reaction_push ----------
create or replace function private.queue_story_reaction_push()
returns trigger
language plpgsql
security definer
set search_path to ''
as $function$
declare
  msg private.messages;
  chat private.conversations;
  owner_id uuid;
  reactor public.profiles;
  dm_id uuid;
  nick text;
  dm_muted timestamptz;
  settings public.user_settings;
begin
  select m.* into msg from private.messages m where m.id = new.message_id;
  if msg.id is null or msg.deleted_at is not null then return null; end if;
  select c.* into chat from private.conversations c where c.id = msg.conversation_id;
  owner_id := coalesce(chat.story_of, chat.close_story_of);
  if owner_id is null or owner_id = new.user_id then return null; end if;
  if private.is_blocked_between(new.user_id, owner_id) then return null; end if;
  select s.* into settings from public.user_settings s where s.user_id = owner_id;
  if settings.user_id is null or not coalesce(settings.notify_social, true) then return null; end if;
  if not exists (select 1 from private.devices d where d.user_id = owner_id) then return null; end if;

  select p.* into reactor from public.profiles p where p.id = new.user_id;
  select c.id into dm_id
  from private.conversations c
  join private.conversation_members m1 on m1.conversation_id = c.id and m1.user_id = owner_id
  join private.conversation_members m2 on m2.conversation_id = c.id and m2.user_id = new.user_id
  where c.type = 'direct'
  limit 1;

  if dm_id is not null then
    select m.nickname, m.muted_until into nick, dm_muted
    from private.conversation_members m
    where m.conversation_id = dm_id and m.user_id = owner_id;
    if dm_muted is not null and dm_muted > now() then return null; end if;
  end if;

  insert into private.push_outbox (kind, recipient_id, payload, dedupe_key)
  values (
    'message',
    owner_id,
    jsonb_build_object(
      'conversationId', coalesce(dm_id::text, ''),
      'messageId', 'story_react:' || new.message_id || ':' || new.user_id || ':' || new.emoji,
      'senderId', new.user_id,
      'senderName', coalesce(nick, nullif(reactor.display_name, ''), reactor.username, 'Someone'),
      'type', case when settings.show_preview then 'story_react' else '' end,
      'request', 'false',
      'senderAvatar', coalesce(reactor.avatar_path, ''),
      'preview', case when settings.show_preview then 'Reacted ' || new.emoji || ' to your story' else '' end,
      'sentAt', (extract(epoch from now()) * 1000)::bigint::text
    ),
    'story_react:' || new.message_id || ':' || new.user_id || ':' || new.emoji
  )
  on conflict (dedupe_key) do nothing;
  return null;
end $function$;

-- #37: Exempt channels and saved messages from 30-day expire_files purge -------------------------------------------
create or replace function private.expire_files() returns void
language plpgsql security definer set search_path = '' as $$
declare
  message uuid;
begin
  for message in
    select m.id
    from private.messages m
    join private.conversations c on c.id = m.conversation_id
    where m.files_gone_at is null
      and m.deleted_at is null
      and c.type not in ('channel', 'saved')
      and m.sent_at < now() - interval '30 days'
      and (m.media ->> 'path' is not null or m.media ->> 'thumb_path' is not null or m.preview ->> 'image_path' is not null)
  loop
    perform private.retire_files(message);
  end loop;
  perform private.queue_files(array[u.path])
  from private.uploads u
  join private.messages m on m.id = split_part(u.path, '/', 3)::uuid
  join private.conversations c on c.id = m.conversation_id
  where m.files_gone_at is not null
    and c.type not in ('channel', 'saved')
    and m.sent_at < now() - interval '30 days'
    and m.media ->> 'thumb_path' = u.path
    and not exists (select 1 from private.file_deletions d where d.path = u.path);
end $$;

-- #38: Prevent deleted left group chats from zombie-reappearing ----------------------------------------------------
create or replace function private.restore_removed() returns trigger
language plpgsql security definer set search_path = '' as $$
begin
  update private.conversation_members me
     set removed = false
   where me.conversation_id = new.conversation_id
     and me.removed
     and me.left_seq is null
     and not me.declined;
  return null;
end $$;

-- #39: Prevent channel follower write-amplification / full-history re-sync DoS -------------------------------------
create or replace function private.clear_chat(conversation uuid, remove boolean) returns void
language plpgsql security definer set search_path = '' as $$
declare
  uid uuid := private.require_user();
  change bigint;
  me_left bigint;
  conv_type text;
begin
  select cm.left_seq, c.type into me_left, conv_type
    from private.conversation_members cm
    join private.conversations c on c.id = cm.conversation_id
   where cm.conversation_id = conversation and cm.user_id = uid;
  if not found then raise exception 'not_found'; end if;

  insert into private.hidden_messages (user_id, message_id)
    select uid, m.id from private.messages m
     where m.conversation_id = conversation
       and m.seq <= coalesce(me_left, m.seq)
    on conflict do nothing;
  delete from private.starred s where s.user_id = uid
    and s.message_id in (select m.id from private.messages m where m.conversation_id = conversation);

  if conv_type = 'channel' then
    select c.change_counter into change from private.conversations c where c.id = conversation;
  else
    update private.conversations c set change_counter = c.change_counter + 1
      where c.id = conversation returning c.change_counter into change;
    if me_left is null then
      update private.messages m set change_seq = change where m.conversation_id = conversation;
    end if;
  end if;

  update private.conversation_members me
     set removed = coalesce(remove, false),
         pinned = case when remove then false else me.pinned end
   where me.conversation_id = conversation and me.user_id = uid;
  perform realtime.send(jsonb_build_object('conversation_id', conversation, 'change_seq', change), 'message', concat('user:', uid), true);
end $$;

create or replace function private.hide_message(message uuid) returns public.message_card
language plpgsql security definer set search_path = '' as $$
declare
  uid uuid := private.require_user();
  m private.messages := private.require_message(message, uid);
  conv_type text := (select c.type from private.conversations c where c.id = m.conversation_id);
  change bigint := m.change_seq;
begin
  insert into private.hidden_messages (user_id, message_id) values (uid, message) on conflict do nothing;
  if conv_type <> 'channel' then
    change := private.next_change(m.conversation_id);
    update private.messages x set change_seq = change where x.id = message returning * into m;
  end if;
  perform realtime.send(
    jsonb_build_object('conversation_id', m.conversation_id, 'change_seq', change), 'message', 'user:' || uid, true);
  return private.card(m, uid);
end $$;

create or replace function private.set_star(message uuid, star boolean) returns public.message_card
language plpgsql security definer set search_path = '' as $$
declare
  uid uuid := private.require_user();
  m private.messages := private.require_message(message, uid);
  conv_type text := (select c.type from private.conversations c where c.id = m.conversation_id);
  change bigint := m.change_seq;
begin
  if star then
    insert into private.starred (user_id, message_id) values (uid, message) on conflict do nothing;
  else
    delete from private.starred s where s.user_id = uid and s.message_id = message;
  end if;
  if conv_type <> 'channel' then
    change := private.next_change(m.conversation_id);
    update private.messages x set change_seq = change where x.id = message returning * into m;
  end if;
  perform realtime.send(jsonb_build_object('conversation_id', m.conversation_id, 'change_seq', change), 'message', 'user:' || uid, true);
  return private.card(m, uid);
end $$;

-- #40 & Low SQL: Live location reachability/deletion checks & ends_at index ----------------------------------------
create index if not exists live_locations_ends_at_idx on private.live_locations (ends_at);

create or replace function private.live_move(message uuid, sealed text) returns void
language plpgsql security definer set search_path = '' as $$
declare
  uid uuid := private.require_user();
  l private.live_locations;
  msg_deleted timestamptz;
begin
  if sealed is null or char_length(sealed) not between 1 and 4000 then raise exception 'invalid_input'; end if;
  select x.* into l from private.live_locations x where x.message_id = message and x.sender_id = uid for update;
  if not found or l.stopped_at is not null or l.ends_at <= now() then raise exception 'ended'; end if;
  select m.deleted_at into msg_deleted from private.messages m where m.id = message;
  if not found or msg_deleted is not null then
    update private.live_locations x set stopped_at = now(), updated_at = now() where x.message_id = message;
    raise exception 'ended';
  end if;
  begin
    perform private.check_can_reach(l.conversation_id, uid);
  exception when others then
    update private.live_locations x set stopped_at = now(), updated_at = now() where x.message_id = message;
    raise exception 'ended';
  end;
  if l.body is not null and l.updated_at > now() - interval '4 seconds' then return; end if;
  update private.live_locations x set body = sealed, updated_at = now() where x.message_id = message;
  perform private.hint(l.conversation_id, 'live', 0);
end $$;

create or replace function private.live_positions(conversation uuid) returns table (
  message_id uuid, sender_id uuid, body text, ends_at timestamptz, stopped_at timestamptz, updated_at timestamptz)
language plpgsql stable security definer set search_path = '' as $$
declare
  uid uuid := private.require_user();
begin
  if not exists (
    select 1 from private.conversation_members c
    where c.conversation_id = conversation and c.user_id = uid and c.left_seq is null and not c.declined
  ) then
    return;
  end if;
  return query select l.message_id, l.sender_id, l.body, l.ends_at, l.stopped_at, l.updated_at
    from private.live_locations l join private.messages m on m.id = l.message_id
    where l.conversation_id = conversation and m.deleted_at is null and l.ends_at > now() - interval '7 days'
    order by l.updated_at desc limit 50;
end $$;

-- #42: Rate-limit & bound trusted_devices and gift_views -----------------------------------------------------------
create or replace function public.device_check(device_secret text, device_name text default null)
returns text
language plpgsql security definer set search_path = '' as $$
declare
  uid uuid := private.require_user();
  claims jsonb := auth.jwt();
  hash text;
  strong boolean;
  session_started timestamptz;
  cutoff timestamptz;
begin
  perform private.check_rate(uid, 'device_check', 60, interval '1 hour');
  if device_secret is null or length(device_secret) < 32 then
    raise exception 'bad_device' using errcode = '22023';
  end if;
  hash := encode(sha256(convert_to(device_secret, 'UTF8')), 'hex');

  update private.trusted_devices
     set last_seen = now(), name = coalesce(left(device_name, 80), name)
   where user_id = uid and device_hash = hash;
  if found then
    return 'trusted';
  end if;

  select exists (
    select 1 from jsonb_array_elements(coalesce(claims -> 'amr', '[]'::jsonb)) m
     where m ->> 'method' in ('otp', 'magiclink', 'email/signup', 'recovery', 'webauthn', 'passkey', 'mfa/webauthn')
  ) into strong;

  if not strong then
    select s.created_at into session_started
      from auth.sessions s
     where s.id = nullif(claims ->> 'session_id', '')::uuid and s.user_id = uid;
    select d.since into cutoff from private.device_check_settings d where d.id;
    strong := session_started is not null and cutoff is not null and session_started < cutoff;
  end if;

  if strong then
    -- Keep at most 25 trusted devices per user, evicting oldest last_seen first.
    delete from private.trusted_devices td
    where td.user_id = uid
      and td.device_hash in (
        select x.device_hash from private.trusted_devices x
        where x.user_id = uid
        order by x.last_seen desc
        offset 24
      );
    insert into private.trusted_devices (user_id, device_hash, name)
    values (uid, hash, left(device_name, 80))
    on conflict (user_id, device_hash) do update set last_seen = now();
    return 'trusted';
  end if;

  return 'needs_code';
end;
$$;

create or replace function private.mark_gift_viewed(p_tx_id uuid, p_message_id text)
returns void
language plpgsql
security definer
set search_path to ''
as $function$
declare
  uid uuid := private.require_user();
begin
  if p_tx_id is null then
    raise exception 'invalid_input';
  end if;
  perform private.check_rate(uid, 'mark_gift_viewed', 200, interval '1 hour');
  if not exists (
    select 1 from private.star_transactions t
    where t.ref_id = p_tx_id
      and t.kind in ('gift_sent', 'gift_received')
      and (
        t.user_id = uid
        or (t.conversation_id is not null and exists (
          select 1 from private.conversation_members m
          where m.conversation_id = t.conversation_id and m.user_id = uid and m.left_seq is null and not m.declined
        ))
      )
  ) then
    return;
  end if;
  insert into private.gift_views (tx_id, user_id, message_id)
  values (p_tx_id, uid, nullif(left(coalesce(p_message_id, ''), 100), ''))
  on conflict (tx_id, user_id) do nothing;
end $function$;

-- #43: Cascade-delete Saved Messages on account deletion -----------------------------------------------------------
create or replace function private.drop_saved_on_delete() returns trigger
language plpgsql security definer set search_path = '' as $$
begin
  delete from private.conversations c where c.type = 'saved' and c.created_by = old.id;
  return old;
end $$;

revoke all on function private.drop_saved_on_delete() from public, anon, authenticated;

drop trigger if exists drop_saved_on_delete on public.profiles;
create trigger drop_saved_on_delete
  before delete on public.profiles
  for each row execute function private.drop_saved_on_delete();

-- Clean up any previously orphaned Saved Messages conversations.
delete from private.conversations c where c.type = 'saved' and c.created_by is null;

-- #63: Preserve album metadata in check_media() for unencrypted media ----------------------------------------------
create or replace function private.check_media(conversation uuid, uid uuid, message uuid, kind text, media jsonb) returns jsonb
language plpgsql stable security definer set search_path = '' as $$
declare
  prefix text := conversation || '/' || uid || '/' || message || '/';
  path text := media ->> 'path';
  thumb text := media ->> 'thumb_path';
  stored jsonb;
  size bigint;
  mime text;
begin
  if jsonb_typeof(media) is distinct from 'object' or path is null or not starts_with(path, prefix)
    or private.media_conversation(path) is null then raise exception 'invalid_media'; end if;
  stored := private.uploaded(path, uid);
  if stored is null then raise exception 'invalid_media'; end if;
  size := (stored ->> 'size')::bigint;
  mime := coalesce(stored ->> 'mimetype', '');
  if kind = 'image' and (mime not in ('image/jpeg', 'image/png', 'image/webp', 'image/gif') or size > 10 * 1024 * 1024) then
    raise exception 'invalid_media';
  end if;
  if kind = 'video' and mime <> 'video/mp4' then raise exception 'invalid_media'; end if;
  if kind = 'voice' and (mime not in ('audio/mp4', 'audio/aac', 'audio/ogg', 'audio/mpeg', 'audio/webm') or size > 16 * 1024 * 1024) then
    raise exception 'invalid_media';
  end if;
  if media ->> 'once' = 'true' then thumb := null; end if;
  if thumb is not null then
    if not starts_with(thumb, prefix) or private.media_conversation(thumb) is null
      or not exists (
        select 1 from private.uploads o where o.path = thumb and o.user_id = uid and o.done
          and o.mime in ('image/jpeg', 'image/webp') and o.size < 512 * 1024) then
      raise exception 'invalid_media';
    end if;
  end if;
  return jsonb_strip_nulls(jsonb_build_object(
    'path', path, 'thumb_path', thumb, 'mime_type', mime, 'size_bytes', size,
    'file_name', left(coalesce(nullif(btrim(media ->> 'file_name'), ''), 'file'), 200),
    'width', private.whole(media ->> 'width', 20000), 'height', private.whole(media ->> 'height', 20000),
    'duration_ms', private.whole(media ->> 'duration_ms', 86400000),
    'album', case when kind in ('image', 'video') and nullif(btrim(media ->> 'album'), '') is not null then left(btrim(media ->> 'album'), 64) end,
    'sticker', case when kind = 'image' and media ->> 'sticker' = 'true' and mime = 'image/webp' and size <= 1024 * 1024 then true end,
    'waveform', case when kind = 'voice' and private.is_waveform(media -> 'waveform') then media -> 'waveform' end,
    'once', case when kind in ('image', 'video', 'voice') and media ->> 'once' = 'true' then true end,
    'hd', case when kind <> 'file' and media ->> 'hd' = 'true' then true end,
    'round', case when kind = 'video' and media ->> 'round' = 'true' then true end));
end $$;

-- Low SQL fixes: join_group_call locking, group call cron cleanup, send_due active-member check,
-- set_disappearing acceptance check, get_starred access check ------------------------------------------------------
create or replace function private.join_group_call(call uuid, device text)
returns jsonb language plpgsql security definer set search_path = '' as $$
declare
  uid uuid := private.require_user();
  g private.group_calls;
begin
  select * into g from private.group_calls where id = call for update;
  if g.id is null then raise exception 'not_found'; end if;
  perform private.require_group_member(g.conversation_id, uid);
  perform private.group_call_tidy(call);
  select * into g from private.group_calls where id = call;
  if g.ended_at is not null then raise exception 'call_over'; end if;
  if (select count(*) from private.group_call_people p
      where p.call_id = call and p.state = 'joined' and p.user_id <> uid) >= private.group_call_max() then
    raise exception 'call_full';
  end if;
  if private.in_direct_call(uid) then raise exception 'busy'; end if;
  insert into private.group_call_people (call_id, user_id, state, device, joined_at, seen_at)
    values (call, uid, 'joined', left(device, 64), now(), now())
    on conflict (call_id, user_id) do update
      set state = 'joined', device = excluded.device, joined_at = now(), left_at = null, seen_at = now();
  delete from private.group_call_signals s where s.call_id = call and s.recipient_id = uid;
  perform private.group_call_stop_ring(call, uid, false);
  perform private.group_call_hint(call);
  return private.group_call_card(call, uid);
end $$;

create or replace function private.tidy_all_group_calls() returns void
language plpgsql security definer set search_path = '' as $$
declare
  call uuid;
begin
  for call in select g.id from private.group_calls g where g.ended_at is null loop
    perform 1 from private.group_calls g where g.id = call for update skip locked;
    if found then
      perform private.group_call_tidy(call);
    end if;
  end loop;
  delete from private.group_calls g where g.ended_at is not null and g.ended_at < now() - interval '7 days';
end $$;

revoke all on function private.tidy_all_group_calls() from public, anon, authenticated;

do $$
begin
  if exists (select 1 from pg_extension where extname = 'pg_cron') then
    if not exists (select 1 from cron.job where jobname = 'tidy-group-calls') then
      perform cron.schedule('tidy-group-calls', '* * * * *', 'select private.tidy_all_group_calls();');
    end if;
  end if;
end $$;

create or replace function private.send_due() returns int
language plpgsql security definer set search_path = '' as $$
declare
  r private.scheduled_messages;
  sent int := 0;
begin
  for r in select s.* from private.scheduled_messages s where s.send_at <= now() and s.failed is null
      order by s.send_at limit 200 for update skip locked loop
    begin
      perform set_config('request.jwt.claims', json_build_object('sub', r.sender_id, 'role', 'authenticated')::text, true);
      perform private.post_message(r.id, r.conversation_id, case when r.envelopes is null then 'text' else 'encrypted' end, r.body, null,
        case when exists (select 1 from private.messages m where m.id = r.reply_to_id and m.conversation_id = r.conversation_id) then r.reply_to_id end, false);
      if r.envelopes is not null then
        update private.messages x set sender_device = r.device where x.id = r.id;
        insert into private.message_envelopes (message_id, user_id, device_id, kind, body)
          select r.id, (e ->> 'user')::uuid, (e ->> 'device')::int, (e ->> 'kind')::smallint, e ->> 'body'
          from jsonb_array_elements(r.envelopes) e
          where private.is_active_member(r.conversation_id, (e ->> 'user')::uuid)
            and exists (select 1 from private.e2e_devices d where d.user_id = (e ->> 'user')::uuid and d.device_id = (e ->> 'device')::int);
      end if;
      delete from private.scheduled_messages s where s.id = r.id;
      sent := sent + 1;
    exception when others then
      update private.scheduled_messages s set failed = left(sqlerrm, 100) where s.id = r.id;
    end;
  end loop;
  perform set_config('request.jwt.claims', '', true);
  return sent;
end $$;

create or replace function private.set_disappearing(conversation uuid, seconds int) returns void
language plpgsql security definer set search_path = '' as $$
declare
  uid uuid := private.require_user();
  change bigint;
begin
  if not private.is_member(conversation, uid) then raise exception 'not_found'; end if;
  perform private.check_can_reach(conversation, uid);
  if not private.all_accepted(conversation) then raise exception 'not_accepted'; end if;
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

create or replace function private.get_starred() returns table (conversation_id uuid, card public.message_card)
language plpgsql stable security definer set search_path = '' as $$
declare
  uid uuid := private.require_user();
begin
  return query
    select m.conversation_id, private.card(m, uid)
    from private.starred s
    join private.messages m on m.id = s.message_id
    join private.conversations c on c.id = m.conversation_id
    join private.conversation_members cm on cm.conversation_id = c.id and cm.user_id = uid
    where s.user_id = uid
      and m.deleted_at is null
      and not cm.declined
      and m.seq <= coalesce(cm.left_seq, m.seq)
      and (
        c.close_story_of is null
        or c.close_story_of = uid
        or (
          cm.left_seq is null
          and not private.is_blocked_between(uid, c.close_story_of)
          and private.are_friends(uid, c.close_story_of)
          and exists (select 1 from private.close_friends cf where cf.user_id = c.close_story_of and cf.friend_id = uid)
        )
      )
    order by s.at desc
    limit 300;
end $$;
